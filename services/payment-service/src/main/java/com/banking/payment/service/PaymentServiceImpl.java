package com.banking.payment.service;

import com.banking.payment.client.AccountClient;
import com.banking.payment.client.AccountDto;
import com.banking.payment.dto.CreatePaymentOrderRequest;
import com.banking.payment.dto.PaymentOrderResponse;
import com.banking.payment.entity.PaymentOrder;
import com.banking.payment.exception.DuplicateIdempotencyException;
import com.banking.payment.exception.InvalidPaymentOrderException;
import com.banking.payment.exception.PaymentNotFoundException;
import com.banking.payment.exception.PaymentProcessingException;
import com.banking.payment.gateway.PaymentGateway;
import com.banking.payment.gateway.PaymentGatewayResult;
import com.banking.payment.model.PaymentStatus;
import com.banking.payment.notifier.PaymentEventNotifier;
import com.banking.payment.repository.PaymentOrderRepository;
import com.banking.payment.security.InternalSecurityEvaluator;
import com.banking.security.helper.SecurityContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService {

    private final PaymentOrderRepository orderRepository;
    private final AccountClient accountClient;
    private final PaymentGateway paymentGateway;
    private final List<PaymentEventNotifier> eventNotifiers;
    private final InternalSecurityEvaluator internalSecurityEvaluator;

    @Override
    @Transactional
    public PaymentOrderResponse createPaymentOrder(CreatePaymentOrderRequest request) {
        UUID userId = SecurityContext.getUserIdFromSecurityContext();
        if (userId == null) {
            throw new InsufficientAuthenticationException("Authenticated user ID not found in security context");
        }
        log.info("Creating payment order: userId={}, merchantId={}, amount={}, customerAccount={}",
                userId, request.merchantId(), request.amount(), request.customerAccountNo());

        var existing = orderRepository.findByIdempotencyKey(request.idempotencyKey());
        if (existing.isPresent()) {
            PaymentOrder existingOrder = existing.get();
            enforceOrderOwnership(existingOrder, false);
            if (!existingOrder.getMerchantId().equals(request.merchantId()) ||
                    existingOrder.getAmount().compareTo(request.amount()) != 0) {
                log.warn("Idempotency conflict: key={}, existing merchant={}, request merchant={}",
                        request.idempotencyKey(), existingOrder.getMerchantId(), request.merchantId());
                throw new DuplicateIdempotencyException("Idempotency key collision with differing order payload: " + request.idempotencyKey());
            }
            log.info("Idempotent replay for payment order: key={}, orderRef={}",
                    request.idempotencyKey(), existingOrder.getOrderReference());
            return mapToResponse(existingOrder);
        }

        verifyCustomerAccountOwnership(request.customerAccountNo(), userId);

        String orderReference = "ORD-" + System.currentTimeMillis() + "-" +
                UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        PaymentOrder order = PaymentOrder.builder()
                .orderReference(orderReference)
                .merchantId(request.merchantId())
                .userId(userId)
                .customerAccountNo(request.customerAccountNo())
                .amount(request.amount())
                .currency(request.currency())
                .status(PaymentStatus.CREATED)
                .idempotencyKey(request.idempotencyKey())
                .build();

        order = orderRepository.save(order);
        log.info("Payment order created: orderRef={}", order.getOrderReference());
        return mapToResponse(order);
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentOrderResponse getPaymentOrder(String orderReference) {
        PaymentOrder order = orderRepository.findByOrderReference(orderReference)
                .orElseThrow(() -> new PaymentNotFoundException("Payment order not found: " + orderReference));
        enforceOrderOwnership(order, true);
        return mapToResponse(order);
    }

    @Override
    @Transactional
    public PaymentOrderResponse processPayment(String orderReference) {
        PaymentOrder order = orderRepository.findByOrderReference(orderReference)
                .orElseThrow(() -> new PaymentNotFoundException("Payment order not found: " + orderReference));

        enforceOrderOwnership(order, false);

        if (order.getStatus() == PaymentStatus.COMPLETED) {
            log.warn("Payment order already completed: {}", orderReference);
            return mapToResponse(order);
        }

        if (order.getStatus() == PaymentStatus.FAILED) {
            log.warn("Payment order is already marked failed: {}", orderReference);
            throw new PaymentProcessingException("Payment order is in a failed state and cannot be processed: " + orderReference);
        }

        log.info("Processing payment order: orderRef={}, amount={}", orderReference, order.getAmount());
        order.setStatus(PaymentStatus.PROCESSING);
        order.setUpdatedAt(Instant.now());
        order = orderRepository.save(order);

        PaymentGatewayResult result = paymentGateway.charge(order);
        if (result.success()) {
            return completePayment(orderReference, result.transactionId());
        }
        return failPayment(orderReference, result.failureReason());
    }

    @Override
    @Transactional
    public PaymentOrderResponse completePayment(String orderReference, UUID transactionId) {
        PaymentOrder order = orderRepository.findByOrderReference(orderReference)
                .orElseThrow(() -> new PaymentNotFoundException("Payment order not found: " + orderReference));

        order.setStatus(PaymentStatus.COMPLETED);
        order.setTransactionId(transactionId);
        order.setUpdatedAt(Instant.now());
        order = orderRepository.save(order);

        notifyListeners(order, "payment.completed");
        return mapToResponse(order);
    }

    @Override
    @Transactional
    public PaymentOrderResponse failPayment(String orderReference, String reason) {
        PaymentOrder order = orderRepository.findByOrderReference(orderReference)
                .orElseThrow(() -> new PaymentNotFoundException("Payment order not found: " + orderReference));

        order.setStatus(PaymentStatus.FAILED);
        order.setFailureReason(reason != null ? reason : "Payment execution failed");
        order.setUpdatedAt(Instant.now());
        order = orderRepository.save(order);

        notifyListeners(order, "payment.failed");
        return mapToResponse(order);
    }

    private void verifyCustomerAccountOwnership(String accountNo, UUID userId) {
        AccountDto account;
        try {
            account = accountClient.getAccount(accountNo);
        } catch (HttpClientErrorException.NotFound ex) {
            throw new InvalidPaymentOrderException("Customer account not found: " + accountNo);
        } catch (Exception ex) {
            log.error("Account verification failed for {}: {}", accountNo, ex.getMessage());
            throw new PaymentProcessingException("Unable to verify customer account availability");
        }
        if (account == null || account.status() == null) {
            throw new PaymentProcessingException("Unable to verify customer account details");
        }
        if (!"ACTIVE".equalsIgnoreCase(account.status())) {
            throw new InvalidPaymentOrderException("Customer account is not active: " + account.status());
        }
        if (!hasPrivilegedRole()) {
            if (account.userId() == null || !userId.equals(account.userId())) {
                throw new AccessDeniedException("Access denied: You do not own customer account " + accountNo);
            }
        }
    }

    private void enforceOrderOwnership(PaymentOrder order, boolean allowInternalRead) {
        if (hasPrivilegedRole()) {
            return;
        }
        if (allowInternalRead && internalSecurityEvaluator != null && internalSecurityEvaluator.isInternalReadAllowed()) {
            return;
        }
        UUID currentUserId = SecurityContext.getUserIdFromSecurityContext();
        if (currentUserId == null || !currentUserId.equals(order.getUserId())) {
            throw new AccessDeniedException("Access denied: You do not own payment order " + order.getOrderReference());
        }
    }

    private boolean hasPrivilegedRole() {
        return SecurityContext.hasRole("ADMIN") || SecurityContext.hasRole("MANAGER");
    }

    private void notifyListeners(PaymentOrder order, String eventType) {
        if (eventNotifiers == null) {
            return;
        }
        for (PaymentEventNotifier notifier : eventNotifiers) {
            try {
                notifier.onPaymentEvent(order, eventType);
            } catch (Exception ex) {
                log.error("Payment notifier {} failed for orderRef={}, eventType={}: {}",
                        notifier.getClass().getSimpleName(), order.getOrderReference(), eventType, ex.getMessage(), ex);
            }
        }
    }

    private PaymentOrderResponse mapToResponse(PaymentOrder order) {
        return PaymentOrderResponse.builder()
                .id(order.getId())
                .orderReference(order.getOrderReference())
                .merchantId(order.getMerchantId())
                .userId(order.getUserId())
                .customerAccountNo(order.getCustomerAccountNo())
                .amount(order.getAmount())
                .currency(order.getCurrency())
                .status(order.getStatus())
                .transactionId(order.getTransactionId())
                .failureReason(order.getFailureReason())
                .createdAt(order.getCreatedAt())
                .build();
    }
}
