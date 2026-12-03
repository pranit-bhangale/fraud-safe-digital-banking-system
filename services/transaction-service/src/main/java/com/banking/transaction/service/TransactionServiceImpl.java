package com.banking.transaction.service;

import com.banking.security.helper.SecurityContext;
import com.banking.transaction.client.AccountClient;
import com.banking.transaction.client.AccountDto;
import com.banking.transaction.dto.TransactionRequest;
import com.banking.transaction.dto.TransactionResponse;
import com.banking.transaction.entity.Saga;
import com.banking.transaction.entity.Transaction;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionServiceImpl implements TransactionService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    private static final Set<TransactionType> OUTGOING_TYPES =
            EnumSet.of(TransactionType.TRANSFER, TransactionType.DEBIT, TransactionType.WITHDRAWAL);
    private static final Set<TransactionStatus> DAILY_LIMIT_STATUSES =
            EnumSet.of(TransactionStatus.PENDING, TransactionStatus.COMPLETED);

    private final TransactionRepository transactionRepository;
    private final AccountClient accountClient;
    private final TransactionSagaOrchestrator sagaOrchestrator;
    private final InternalSecurityEvaluator internalSecurityEvaluator;

    @Override
    public TransactionResponse createNewTransaction(TransactionRequest request, String idempotencyKey) {
        TransactionType type = validateRequest(request);
        String normalizedIdempotencyKey = normalizeIdempotencyKey(idempotencyKey);
        UUID userId = SecurityContext.getUserIdFromSecurityContext();
        if (userId == null) {
            throw new TransactionException("Authenticated user ID not found in security context", HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        }

        if (normalizedIdempotencyKey != null) {
            Optional<Transaction> existingOpt = this.transactionRepository.findByUserIdAndIdempotencyKey(userId, normalizedIdempotencyKey);
            if (existingOpt.isPresent()) {
                Transaction existing = existingOpt.get();
                ensureIdempotentMatch(existing, request, type);
                log.info("[TransactionService:IdempotentReplay] [TxnId={}] Returning existing transaction for key={}",
                        existing.getReferenceNo(), normalizedIdempotencyKey);
                return mapToResponse(existing, resolveCompletionMessage(existing));
            }
        }

        AccountDto senderAccount = fetchActiveAccount(request.senderAccountNo(), "Sender");
        if (!hasPrivilegedRole()) {
            if (senderAccount.userId() == null || !userId.equals(senderAccount.userId())) {
                throw new TransactionException("Access denied: You do not own sender account " + request.senderAccountNo(), HttpStatus.FORBIDDEN, "FORBIDDEN");
            }
        }
        if (type == TransactionType.TRANSFER && "FIXED_DEPOSIT".equalsIgnoreCase(senderAccount.type())) {
            throw new InvalidTransactionException("Transfers are not permitted from FIXED_DEPOSIT accounts");
        }
        if (OUTGOING_TYPES.contains(type)) {
            verifySufficientAvailableBalance(senderAccount, request.senderAccountNo(), request.amount());
            verifyDailyTransferLimit(senderAccount, request.senderAccountNo(), request.amount());
        }

        Long receiverAccountNo = null;
        if (type == TransactionType.TRANSFER) {
            receiverAccountNo = request.receiverAccountNo();
            verifyActiveReceiverAccount(receiverAccountNo);
        }

        String referenceNo = generateReferenceNo();
        String accountType = request.accountType() != null && !request.accountType().isBlank()
                ? request.accountType()
                : (senderAccount.type() != null && !senderAccount.type().isBlank() ? senderAccount.type() : "SAVING");

        Transaction transaction = Transaction.builder()
                .userId(userId)
                .referenceNo(referenceNo)
                .idempotencyKey(normalizedIdempotencyKey)
                .accountNo(request.senderAccountNo())
                .receiverAccountNo(receiverAccountNo)
                .accountType(accountType)
                .type(type)
                .status(TransactionStatus.PENDING)
                .amount(request.amount())
                .description(request.description())
                .transactionDate(Instant.now())
                .build();

        Transaction saved;
        try {
            saved = this.sagaOrchestrator.persistTransactionAndSaga(transaction);
        } catch (DataIntegrityViolationException ex) {
            if (normalizedIdempotencyKey != null) {
                Optional<Transaction> raced = this.transactionRepository.findByUserIdAndIdempotencyKey(userId, normalizedIdempotencyKey);
                if (raced.isPresent()) {
                    Transaction existing = raced.get();
                    ensureIdempotentMatch(existing, request, type);
                    log.info("[TransactionService:IdempotentRace] [TxnId={}] Returning concurrent transaction for key={}",
                            existing.getReferenceNo(), normalizedIdempotencyKey);
                    return mapToResponse(existing, resolveCompletionMessage(existing));
                }
            }
            throw ex;
        }

        log.info("[TransactionService:Initiated] [TxnId={}] [Sender={}] [Receiver={}] [Amount={}] [Type={}]",
                saved.getReferenceNo(), saved.getAccountNo(), saved.getReceiverAccountNo(), saved.getAmount(), saved.getType());

        this.sagaOrchestrator.startSaga(saved);
        this.sagaOrchestrator.awaitCompletion(saved.getReferenceNo());

        Transaction finalTxn = this.transactionRepository.findByReferenceNo(saved.getReferenceNo()).orElse(saved);
        return mapToResponse(finalTxn, resolveCompletionMessage(finalTxn));
    }

    private String normalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidTransactionException("Idempotency-Key must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        return trimmed;
    }

    private void ensureIdempotentMatch(Transaction existing, TransactionRequest request, TransactionType requestedType) {
        Long expectedReceiver = requestedType == TransactionType.TRANSFER ? request.receiverAccountNo() : null;
        boolean sameSender = Objects.equals(existing.getAccountNo(), request.senderAccountNo());
        boolean sameReceiver = Objects.equals(existing.getReceiverAccountNo(), expectedReceiver);
        boolean sameType = existing.getType() == requestedType;
        boolean sameAmount = existing.getAmount() != null && request.amount() != null
                && existing.getAmount().compareTo(request.amount()) == 0;
        if (!sameSender || !sameReceiver || !sameType || !sameAmount) {
            throw new TransactionException(
                    "Idempotency-Key has already been used with different transaction parameters",
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT"
            );
        }
    }

    private void verifySufficientAvailableBalance(AccountDto senderAccount, Long senderAccountNo, BigDecimal requestedAmount) {
        BigDecimal available = senderAccount.availableBalance();
        if (available != null && available.compareTo(requestedAmount) < 0) {
            throw new InvalidTransactionException(
                    "Insufficient available balance on account " + senderAccountNo
                            + ": available=" + available + ", requested=" + requestedAmount
            );
        }
    }

    private void verifyDailyTransferLimit(AccountDto senderAccount, Long senderAccountNo, BigDecimal requestedAmount) {
        BigDecimal dailyLimit = senderAccount.dailyTransferLimit();
        if (dailyLimit == null) {
            return;
        }
        if (dailyLimit.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException(
                    "Outgoing transfers and debits are not permitted for account type " + senderAccount.type()
            );
        }
        Instant startOfUtcDay = LocalDate.now(ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC).toInstant();
        BigDecimal usedToday = Optional.ofNullable(
                this.transactionRepository.sumOutgoingAmountSince(
                        senderAccountNo, startOfUtcDay, OUTGOING_TYPES, DAILY_LIMIT_STATUSES
                )
        ).orElse(BigDecimal.ZERO);
        if (usedToday.add(requestedAmount).compareTo(dailyLimit) > 0) {
            throw new InvalidTransactionException(
                    "Daily transfer limit exceeded for account " + senderAccountNo
                            + ": limit=" + dailyLimit + ", usedToday=" + usedToday + ", requested=" + requestedAmount
            );
        }
    }

    private void verifyActiveReceiverAccount(Long accountNo) {
        AccountDto.AccountInformationDto statusInfo;
        try {
            statusInfo = this.accountClient.getAccountStatus(accountNo);
        } catch (HttpClientErrorException.NotFound ex) {
            throw new InvalidTransactionException("Receiver account not found: " + accountNo);
        } catch (Exception ex) {
            log.error("[TransactionService:Validate] Receiver account verification failed for {}: {}", accountNo, ex.getMessage());
            throw new TransactionException("Unable to verify receiver account availability",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }
        if (statusInfo == null || statusInfo.status() == null) {
            throw new TransactionException("Unable to verify receiver account details",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }
        if (!"ACTIVE".equalsIgnoreCase(statusInfo.status())) {
            throw new InvalidTransactionException("Receiver account is not active: " + statusInfo.status());
        }
    }

    private AccountDto fetchActiveAccount(Long accountNo, String roleLabel) {
        AccountDto account;
        try {
            account = this.accountClient.getAccount(accountNo);
        } catch (HttpClientErrorException.NotFound ex) {
            throw new InvalidTransactionException(roleLabel + " account not found: " + accountNo);
        } catch (Exception ex) {
            log.error("[TransactionService:Validate] {} account verification failed for {}: {}", roleLabel, accountNo, ex.getMessage());
            throw new TransactionException("Unable to verify " + roleLabel.toLowerCase() + " account availability",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }
        if (account == null || account.status() == null) {
            throw new TransactionException("Unable to verify " + roleLabel.toLowerCase() + " account details",
                    HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_SERVICE_UNAVAILABLE");
        }
        if (!"ACTIVE".equalsIgnoreCase(account.status())) {
            throw new InvalidTransactionException(roleLabel + " account is not active: " + account.status());
        }
        return account;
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

    private TransactionType validateRequest(TransactionRequest request) {
        if (request == null) {
            throw new InvalidTransactionException("Transaction request must not be null");
        }
        if (request.senderAccountNo() == null || request.senderAccountNo() <= 0) {
            throw new InvalidTransactionException("Sender account number is required");
        }
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException("Transaction amount must be strictly greater than zero");
        }
        TransactionType type = request.transactionType() != null ? request.transactionType() : TransactionType.TRANSFER;
        if (type == TransactionType.OPENING) {
            throw new InvalidTransactionException("OPENING transaction type is reserved for internal account creation");
        }
        if (type == TransactionType.TRANSFER) {
            if (request.receiverAccountNo() == null || request.receiverAccountNo() <= 0) {
                throw new InvalidTransactionException("Receiver account number is required for TRANSFER transactions");
            }
            if (request.receiverAccountNo().equals(request.senderAccountNo())) {
                throw new InvalidTransactionException("Sender and receiver account numbers cannot be identical");
            }
        }
        return type;
    }

    private boolean hasPrivilegedRole() {
        return SecurityContext.hasRole("ADMIN") || SecurityContext.hasRole("MANAGER");
    }

    private String generateReferenceNo() {
        return "TXN-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private TransactionResponse mapToResponse(Transaction t, String message) {
        Saga saga = this.sagaOrchestrator.findSaga(t).orElse(null);
        return TransactionResponse.builder()
                .transactionId(t.getId())
                .userId(t.getUserId())
                .referenceNo(t.getReferenceNo())
                .senderAccountNo(t.getAccountNo())
                .receiverAccountNo(t.getReceiverAccountNo())
                .accountType(t.getAccountType())
                .type(t.getType())
                .transactionStatus(t.getStatus())
                .sagaId(saga != null ? saga.getId() : null)
                .sagaState(saga != null ? saga.getSagaState() : null)
                .amount(t.getAmount())
                .balanceAfter(t.getBalanceAfter())
                .fraudScore(t.getFraudScore())
                .rejectionReasons(t.getRejectionReasons())
                .description(t.getDescription())
                .message(message)
                .transactionDate(t.getTransactionDate())
                .build();
    }

    private String resolveCompletionMessage(Transaction transaction) {
        return switch (transaction.getStatus()) {
            case COMPLETED -> "Transaction completed successfully";
            case REJECTED_FRAUD -> transaction.getRejectionReasons() != null
                    ? "Transaction rejected by fraud detection: " + transaction.getRejectionReasons()
                    : "Transaction rejected by fraud detection";
            case FAILED -> transaction.getRejectionReasons() != null
                    ? "Transaction failed: " + transaction.getRejectionReasons()
                    : "Transaction failed";
            default -> "Transaction initiated, evaluating fraud risk prior to account debit";
        };
    }
}
