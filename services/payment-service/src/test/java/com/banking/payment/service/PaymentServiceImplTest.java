package com.banking.payment.service;

import com.banking.payment.client.AccountClient;
import com.banking.payment.client.AccountDto;
import com.banking.payment.dto.CreatePaymentOrderRequest;
import com.banking.payment.dto.PaymentOrderResponse;
import com.banking.payment.entity.PaymentOrder;
import com.banking.payment.gateway.PaymentGateway;
import com.banking.payment.gateway.PaymentGatewayResult;
import com.banking.payment.interceptor.PaymentConsoleLogger;
import com.banking.payment.model.PaymentStatus;
import com.banking.payment.repository.PaymentOrderRepository;
import com.banking.payment.security.InternalSecurityEvaluator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceImplTest {

    @Mock
    private PaymentOrderRepository orderRepository;

    @Mock
    private AccountClient accountClient;

    @Mock
    private PaymentGateway paymentGateway;

    @Mock
    private PaymentConsoleLogger consoleLogger;

    @Mock
    private InternalSecurityEvaluator internalSecurityEvaluator;

    private PaymentServiceImpl paymentService;
    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        paymentService = new PaymentServiceImpl(
                orderRepository, accountClient, paymentGateway, List.of(consoleLogger), internalSecurityEvaluator);
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject(userId.toString())
                .claim("username", "johndoe")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Complete Payment: Prints final payment data to console via PaymentEventNotifier")
    void shouldPrintFinalPaymentDataToConsole() {
        UUID merchantId = UUID.randomUUID();
        PaymentOrder order = PaymentOrder.builder()
                .id(UUID.randomUUID())
                .orderReference("ORD-9999")
                .merchantId(merchantId)
                .userId(userId)
                .customerAccountNo("ACC-12345")
                .amount(new BigDecimal("150.00"))
                .currency("USD")
                .status(PaymentStatus.PROCESSING)
                .idempotencyKey("idem-key-1")
                .build();

        when(orderRepository.findByOrderReference("ORD-9999")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));

        UUID txnId = UUID.randomUUID();
        PaymentOrderResponse response = paymentService.completePayment("ORD-9999", txnId);

        assertEquals(PaymentStatus.COMPLETED, response.status());
        assertEquals(userId, response.userId());
        verify(consoleLogger).onPaymentEvent(any(PaymentOrder.class), eq("payment.completed"));
    }

    @Test
    @DisplayName("Process Payment: Delegates to PaymentGateway and logs failed outcome when gateway declines")
    void shouldDelegateToGatewayAndNotifyOnFailure() {
        PaymentOrder order = PaymentOrder.builder()
                .id(UUID.randomUUID())
                .orderReference("ORD-8888")
                .merchantId(UUID.randomUUID())
                .userId(userId)
                .customerAccountNo("ACC-12345")
                .amount(new BigDecimal("75.00"))
                .currency("USD")
                .status(PaymentStatus.CREATED)
                .idempotencyKey("idem-key-2")
                .build();

        when(orderRepository.findByOrderReference("ORD-8888")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));
        when(paymentGateway.charge(any(PaymentOrder.class)))
                .thenReturn(PaymentGatewayResult.failed("Insufficient funds"));

        PaymentOrderResponse response = paymentService.processPayment("ORD-8888");

        assertEquals(PaymentStatus.FAILED, response.status());
        assertEquals("Insufficient funds", response.failureReason());
        verify(consoleLogger).onPaymentEvent(any(PaymentOrder.class), eq("payment.failed"));
    }

    @Test
    @DisplayName("IDOR Protection: Rejects creating, reading, or paying orders for another user's account")
    void shouldRejectIdorAccessOnPaymentOrders() {
        CreatePaymentOrderRequest createReq = CreatePaymentOrderRequest.builder()
                .merchantId(UUID.randomUUID())
                .customerAccountNo("ACC-OTHER")
                .amount(new BigDecimal("50.00"))
                .idempotencyKey("idem-other")
                .build();

        when(orderRepository.findByIdempotencyKey("idem-other")).thenReturn(Optional.empty());
        when(accountClient.getAccount("ACC-OTHER"))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(UUID.randomUUID(), "ACTIVE")));

        assertThrows(AccessDeniedException.class, () -> paymentService.createPaymentOrder(createReq));

        PaymentOrder otherOrder = PaymentOrder.builder()
                .id(UUID.randomUUID())
                .orderReference("ORD-OTHER")
                .merchantId(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .customerAccountNo("ACC-OTHER")
                .amount(new BigDecimal("50.00"))
                .status(PaymentStatus.CREATED)
                .idempotencyKey("idem-other")
                .build();

        when(orderRepository.findByOrderReference("ORD-OTHER")).thenReturn(Optional.of(otherOrder));
        when(internalSecurityEvaluator.isInternalReadAllowed()).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> paymentService.getPaymentOrder("ORD-OTHER"));
        assertThrows(AccessDeniedException.class, () -> paymentService.processPayment("ORD-OTHER"));
    }
}
