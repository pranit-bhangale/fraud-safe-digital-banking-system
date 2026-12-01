package com.banking.transaction.service;

import com.banking.security.helper.SecurityContext;
import com.banking.transaction.client.AccountClient;
import com.banking.transaction.client.AccountDto;
import com.banking.transaction.dto.TransactionRequest;
import com.banking.transaction.dto.TransactionResponse;
import com.banking.transaction.entity.Transaction;
import com.banking.transaction.exception.InsufficientFundsException;
import com.banking.transaction.exception.InvalidTransactionException;
import com.banking.transaction.exception.TransactionException;
import com.banking.transaction.exception.TransactionNotFoundException;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import com.banking.transaction.repository.TransactionRepository;
import com.banking.transaction.saga.TransactionSagaOrchestrator;
import com.banking.transaction.security.InternalSecurityEvaluator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionServiceImpl implements TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountClient accountClient;
    private final TransactionSagaOrchestrator sagaOrchestrator;
    private final InternalSecurityEvaluator internalSecurityEvaluator;

    @Override
    @Transactional
    public TransactionResponse createNewTransaction(TransactionRequest request) {
        validateRequest(request);
        UUID userId = SecurityContext.getUserIdFromSecurityContext();
        if (userId == null) {
            throw new TransactionException("Authenticated user ID not found in security context",
                    HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        }

        AccountDto account;
        try {
            account = this.accountClient.getAccount(request.senderAccountNo());
        } catch (HttpClientErrorException.NotFound ex) {
            throw new InvalidTransactionException("Sender account not found: " + request.senderAccountNo());
        } catch (Exception ex) {
            log.error("[TransactionService:Validate] Account verification failed for {}: {}",
                    request.senderAccountNo(), ex.getMessage());
            throw new TransactionException("Unable to verify sender account availability",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }

        if (account == null || account.status() == null) {
            throw new TransactionException("Unable to verify sender account details",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }
        if (!"ACTIVE".equalsIgnoreCase(account.status())) {
            throw new InvalidTransactionException("Sender account is not active: " + account.status());
        }
        if (!hasPrivilegedRole()) {
            if (account.userId() == null || !userId.equals(account.userId())) {
                throw new TransactionException("Access denied: You do not own sender account " + request.senderAccountNo(),
                        HttpStatus.FORBIDDEN, "FORBIDDEN");
            }
        }

        String referenceNo = generateReferenceNo();
        TransactionType type = request.transactionType() != null ? request.transactionType() : TransactionType.TRANSFER;
        String accountType = request.accountType() != null && !request.accountType().isBlank() ? request.accountType() : "SAVINGS";
        Transaction transaction = Transaction.builder()
                .userId(userId)
                .referenceNo(referenceNo)
                .accountNo(request.senderAccountNo())
                .receiverAccountNo(request.receiverAccountNo())
                .accountType(accountType)
                .type(type)
                .status(TransactionStatus.PENDING)
                .amount(request.amount())
                .description(request.description())
                .transactionDate(Instant.now())
                .build();
        Transaction saved = this.transactionRepository.save(transaction);
        log.info("[TransactionService:Initiated] [TxnId={}] [Sender={}] [Receiver={}] [Amount={}] [Type={}]",
                saved.getReferenceNo(), saved.getAccountNo(), saved.getReceiverAccountNo(), saved.getAmount(), saved.getType());

        this.sagaOrchestrator.startSaga(saved);

        return mapToResponse(saved, "Transaction initiated, evaluating fraud risk prior to account debit");
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionResponse getTransactionByReference(String referenceNo) {
        Transaction transaction = this.transactionRepository.findByReferenceNo(referenceNo)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction not found for reference: " + referenceNo));
        enforceReadOwnership(transaction);
        return mapToResponse(transaction, null);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionResponse getTransactionById(UUID id) {
        Transaction transaction = this.transactionRepository.findById(id)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction not found for id: " + id));
        enforceReadOwnership(transaction);
        return mapToResponse(transaction, null);
    }

    private void enforceReadOwnership(Transaction transaction) {
        if (hasPrivilegedRole() || internalSecurityEvaluator.isInternalReadAllowed()) {
            return;
        }
        UUID currentUserId = SecurityContext.getUserIdFromSecurityContext();
        if (currentUserId == null || !currentUserId.equals(transaction.getUserId())) {
            throw new TransactionException("Access denied: You do not own this transaction",
                    HttpStatus.FORBIDDEN, "FORBIDDEN");
        }
    }

    private boolean hasPrivilegedRole() {
        return SecurityContext.hasRole("ADMIN") || SecurityContext.hasRole("MANAGER");
    }

    private void validateRequest(TransactionRequest request) {
        if (request == null) {
            throw new InvalidTransactionException("Transaction request must not be null");
        }
        if (request.senderAccountNo() == null || request.senderAccountNo().isBlank()) {
            throw new InvalidTransactionException("Sender account number is required");
        }
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException("Transaction amount must be strictly greater than zero");
        }
        if (request.receiverAccountNo() != null && request.receiverAccountNo().equalsIgnoreCase(request.senderAccountNo())) {
            throw new InvalidTransactionException("Sender and receiver account numbers cannot be identical");
        }
    }

    private String generateReferenceNo() {
        return "TXN-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private TransactionResponse mapToResponse(Transaction t, String message) {
        return TransactionResponse.builder()
                .transactionId(t.getId())
                .userId(t.getUserId())
                .referenceNo(t.getReferenceNo())
                .senderAccountNo(t.getAccountNo())
                .receiverAccountNo(t.getReceiverAccountNo())
                .type(t.getType())
                .transactionStatus(t.getStatus())
                .amount(t.getAmount())
                .balanceAfter(t.getBalanceAfter())
                .fraudScore(t.getFraudScore())
                .description(t.getDescription())
                .message(message)
                .transactionDate(t.getTransactionDate())
                .build();
    }
}
