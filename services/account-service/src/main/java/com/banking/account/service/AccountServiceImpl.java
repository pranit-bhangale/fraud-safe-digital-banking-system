package com.banking.account.service;

import com.banking.account.client.TransactionGrpcClient;
import com.banking.account.client.UserClient;
import com.banking.account.dto.AccountCreationRequest;
import com.banking.account.dto.AccountDetail;
import com.banking.account.dto.AccountStatusResponse;
import com.banking.account.dto.BalanceOperationRequest;
import com.banking.account.dto.BalanceOperationResponse;
import com.banking.account.entity.Account;
import com.banking.account.entity.ProcessedTransaction;
import com.banking.account.exception.AccountException;
import com.banking.account.exception.GrpcException;
import com.banking.account.exception.ResourceNotFoundException;
import com.banking.account.model.AccountStatus;
import com.banking.account.model.BalanceOperationType;
import com.banking.account.repository.AccountRepository;
import com.banking.account.repository.ProcessedTransactionRepository;
import com.banking.account.security.InternalSecurityEvaluator;
import com.banking.security.helper.SecurityContext;
import com.banking.transaction.grpc.CreateInitialTransactionResponse;
import jakarta.persistence.OptimisticLockException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.CompletionException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountServiceImpl implements AccountService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long ACCOUNT_NUMBER_MIN = 10_000_000_000_000L;
    private static final long ACCOUNT_NUMBER_BOUND = 100_000_000_000_000L;
    private final AccountRepository repository;
    private final UserClient userClient;
    private final TransactionGrpcClient transactionGrpcClient;
    private final ProcessedTransactionRepository processedTransactionRepository;
    private final InternalSecurityEvaluator internalSecurityEvaluator;

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public Long createNewAccount(AccountCreationRequest request) {
        UUID userId = SecurityContext.getUserIdFromSecurityContext();
        if (userId == null) {
            throw new AccountException("Authenticated user ID not found in security context",
                    HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        }
        log.info("Processing account creation request: userId={}, type={}, requestedBalance={}",
                userId, request.type(), request.balance());

        // Edge case 1: Validate minimum opening balance against account type policies
        BigDecimal minOpeningBalance = request.type().getMinimumOpeningBalance();
        if (request.balance() != null && request.balance().compareTo(minOpeningBalance) < 0) {
            log.warn("Account creation rejected: deposit {} is below minimum {} for type {}",
                    request.balance(), minOpeningBalance, request.type());
            throw new AccountException("Initial deposit of $" + request.balance() +
                    " is below the minimum required opening balance of $" + minOpeningBalance + " for " + request.type(),
                    HttpStatus.BAD_REQUEST, "INSUFFICIENT_INITIAL_DEPOSIT");
        }

        // Edge case 2: Verify user existence in user-service
        boolean userExists = this.userClient.existsByUserId(userId);
        if (!userExists) {
            throw new ResourceNotFoundException("User not found: " + userId);
        }

        // Edge case 3: Collision-safe unique 14-digit numeric account number generation with retry loop
        Long accountNo = generateUniqueAccountNumber();

        // Edge case 4: Account initially created in PENDING status until initial opening ledger transaction is recorded
        Account account = Account.builder()
                .accountNo(accountNo)
                .userId(userId)
                .accountType(request.type())
                .accountStatus(AccountStatus.PENDING)
                .balance(request.balance() != null ? request.balance() : BigDecimal.ZERO)
                .reservedBalance(BigDecimal.ZERO)
                .build();
        account = this.repository.save(account);

        // Edge case 5: Record opening ledger transaction via gRPC in transaction-service
        CreateInitialTransactionResponse response;
        try {
            response = this.transactionGrpcClient.createInitialTransaction(account).join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.error("Failed to record initial transaction via gRPC: accountNo={}, error={}", account.getAccountNo(), cause.getMessage());
            throw new GrpcException("Transaction service unavailable for opening deposit registration");
        }
        if (!response.getSuccess()) {
            throw new GrpcException("Failed to record initial transaction: " + response.getMessage());
        }

        // Activate account upon confirmed opening transaction
        account.setAccountStatus(AccountStatus.ACTIVE);
        this.repository.save(account);

        log.info("Account successfully created and activated: accountNo={}, userId={}, initialBalance={}",
                account.getAccountNo(), account.getUserId(), account.getBalance());
        return account.getAccountNo();
    }

    private Long generateUniqueAccountNumber() {
        for (int attempt = 1; attempt <= 5; attempt++) {
            Long candidate = generateAccountNumber();
            if (!this.repository.existsByAccountNo(candidate)) {
                return candidate;
            }
            log.warn("Account number collision detected on attempt {}: candidate={}, retrying...", attempt, candidate);
        }
        throw new AccountException("Failed to generate a unique account number after multiple attempts",
                HttpStatus.INTERNAL_SERVER_ERROR, "ACCOUNT_GENERATION_FAILED");
    }

    public static Long generateAccountNumber() {
        return RANDOM.nextLong(ACCOUNT_NUMBER_MIN, ACCOUNT_NUMBER_BOUND);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class, readOnly = true)
    public AccountDetail fetchAccountDetail(Long accountNo, int page, int size) {
        Account account = this.repository.findByAccountNo(accountNo)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + accountNo));

        if (!hasPrivilegedOrInternalReadAccess()) {
            UUID currentUserId = SecurityContext.getUserIdFromSecurityContext();
            if (currentUserId == null || !currentUserId.equals(account.getUserId())) {
                throw new AccountException("Access denied: You do not own this account",
                        HttpStatus.FORBIDDEN, "FORBIDDEN");
            }
        }

        AccountDetail.UserInformation user = this.userClient.getUserById(account.getUserId());
        AccountDetail.PaginatedTransactionHistory history;
        try {
            history = this.transactionGrpcClient
                    .getTransactionHistory(account.getUserId(), account.getAccountNo(), page, size)
                    .join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.warn("Transaction service unavailable, returning empty history: accountNo={}, error={}",
                    accountNo, cause.getMessage());
            history = AccountDetail.PaginatedTransactionHistory.empty(page, size);
        }
        return AccountDetail.builder()
                .user(user)
                .account(AccountDetail.AccountInformation.builder()
                        .id(account.getId())
                        .userId(account.getUserId())
                        .accountNo(account.getAccountNo())
                        .type(account.getAccountType())
                        .status(account.getAccountStatus())
                        .balance(account.getBalance())
                        .reservedBalance(account.getReservedBalance())
                        .availableBalance(account.getAvailableBalance())
                        .dailyTransferLimit(account.getAccountType() != null
                                ? account.getAccountType().getDailyTransferLimit()
                                : null)
                        .history(history)
                        .build())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public AccountStatusResponse fetchAccountStatus(Long accountNo) {
        Account account = this.repository.findByAccountNo(accountNo)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + accountNo));
        return new AccountStatusResponse(
                account.getAccountNo(),
                account.getAccountType(),
                account.getAccountStatus(),
                account.getAccountType() != null ? account.getAccountType().getDailyTransferLimit() : null
        );
    }

    private boolean hasPrivilegedOrInternalReadAccess() {
        return SecurityContext.hasRole("ADMIN")
                || SecurityContext.hasRole("MANAGER")
                || internalSecurityEvaluator.isInternalReadAllowed();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    @Retryable(retryFor = {OptimisticLockingFailureException.class, OptimisticLockException.class}, maxAttempts = 3, backoff = @Backoff(delay = 50))
    public BalanceOperationResponse reserveBalance(Long accountNo, BalanceOperationRequest request) {
        return executeBalanceOperation(accountNo, request, BalanceOperationType.RESERVE);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    @Retryable(retryFor = {OptimisticLockingFailureException.class, OptimisticLockException.class}, maxAttempts = 3, backoff = @Backoff(delay = 50))
    public BalanceOperationResponse releaseBalance(Long accountNo, BalanceOperationRequest request) {
        return executeBalanceOperation(accountNo, request, BalanceOperationType.RELEASE);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    @Retryable(retryFor = {OptimisticLockingFailureException.class, OptimisticLockException.class}, maxAttempts = 3, backoff = @Backoff(delay = 50))
    public BalanceOperationResponse debitBalance(Long accountNo, BalanceOperationRequest request) {
        return executeBalanceOperation(accountNo, request, BalanceOperationType.DEBIT);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    @Retryable(retryFor = {OptimisticLockingFailureException.class, OptimisticLockException.class}, maxAttempts = 3, backoff = @Backoff(delay = 50))
    public BalanceOperationResponse creditBalance(Long accountNo, BalanceOperationRequest request) {
        return executeBalanceOperation(accountNo, request, BalanceOperationType.CREDIT);
    }

    private BalanceOperationResponse executeBalanceOperation(Long accountNo, BalanceOperationRequest request, BalanceOperationType type) {
        String operationType = type.name();
        if (processedTransactionRepository.existsByTransactionIdAndSagaIdAndOperationType(
                request.transactionId(), request.sagaId(), type)) {
            var existing = processedTransactionRepository
                    .findByTransactionIdAndSagaIdAndOperationType(request.transactionId(), request.sagaId(), type)
                    .orElseThrow();
            log.info("Idempotent replay for {}: txnId={}, sagaId={}, returning cached result: {}",
                    operationType, request.transactionId(), request.sagaId(), existing.getResultStatus());
            return existing.getResultStatus().equals("SUCCESS")
                    ? BalanceOperationResponse.success(
                    request.transactionId(), request.sagaId(), accountNo,
                    existing.getAmount(), existing.getResultMessage())
                    : BalanceOperationResponse.failure(
                    request.transactionId(), request.sagaId(), accountNo,
                    BigDecimal.ZERO, existing.getResultMessage());
        }

        Account account = this.repository.findByAccountNo(accountNo)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + accountNo));
        UUID actorUserId = resolveUserId(account.getUserId());

        if (account.getAccountStatus() != AccountStatus.ACTIVE) {
            return recordAndReturnFailure(request, accountNo, type,
                    account.getBalance(),
                    "Account not active: " + account.getAccountStatus(), actorUserId);
        }

        BigDecimal previousBalance = account.getBalance();
        String message;
        try {
            switch (type) {
                case RESERVE -> {
                    if (!account.canReserve(request.amount())) {
                        throw new IllegalStateException("Insufficient available balance to reserve");
                    }
                    account.setReservedBalance(account.getReservedBalance().add(request.amount()));
                    message = "Balance reserved";
                }
                case RELEASE -> {
                    BigDecimal currentReserved = account.getReservedBalance() != null
                            ? account.getReservedBalance()
                            : BigDecimal.ZERO;
                    BigDecimal releaseAmount = currentReserved.min(request.amount());
                    account.setReservedBalance(currentReserved.subtract(releaseAmount));
                    message = releaseAmount.compareTo(BigDecimal.ZERO) > 0
                            ? "Reserved balance released"
                            : "No reserved balance to release";
                }
                case DEBIT -> {
                    if (account.getReservedBalance().compareTo(request.amount()) >= 0) {
                        account.setBalance(account.getBalance().subtract(request.amount()));
                        account.setReservedBalance(account.getReservedBalance().subtract(request.amount()));
                        message = "Balance debited from reserved amount";
                    } else if (account.getAvailableBalance().compareTo(request.amount()) >= 0) {
                        account.setBalance(account.getBalance().subtract(request.amount()));
                        message = "Balance debited directly";
                    } else {
                        throw new IllegalStateException("Insufficient available balance for debit");
                    }
                }
                case CREDIT -> {
                    account.setBalance(account.getBalance().add(request.amount()));
                    message = "Balance credited";
                }
                default -> throw new IllegalArgumentException("Unsupported balance operation type: " + type);
            }

            Account saved = this.repository.save(account);
            log.info("Balance operation {} for account {}: txnId={}, sagaId={}, amount={}, newBalance={}, reserved={}",
                    type, accountNo, request.transactionId(), request.sagaId(), request.amount(),
                    saved.getBalance(), saved.getReservedBalance());

            recordProcessedTransaction(request, accountNo, type, "SUCCESS", message, actorUserId);

            BigDecimal reportedBalance = (type == BalanceOperationType.RESERVE || type == BalanceOperationType.RELEASE)
                    ? saved.getAvailableBalance()
                    : saved.getBalance();

            return BalanceOperationResponse.success(
                    request.transactionId(), request.sagaId(), accountNo,
                    reportedBalance, message);

        } catch (Exception e) {
            log.warn("Balance operation {} failed: txnId={}, sagaId={}, error={}",
                    type, request.transactionId(), request.sagaId(), e.getMessage());
            return recordAndReturnFailure(request, accountNo, type, previousBalance, e.getMessage(), actorUserId);
        }
    }

    private UUID resolveUserId(UUID fallbackUserId) {
        UUID contextUserId = SecurityContext.getUserIdFromSecurityContext();
        return contextUserId != null ? contextUserId : fallbackUserId;
    }

    private BalanceOperationResponse recordAndReturnFailure(BalanceOperationRequest request, Long accountNo,
                                                            BalanceOperationType operationType, BigDecimal balance,
                                                            String message, UUID userId) {
        recordProcessedTransaction(request, accountNo, operationType, "FAILURE", message, userId);
        return BalanceOperationResponse.failure(
                request.transactionId(), request.sagaId(), accountNo, balance, message);
    }

    private void recordProcessedTransaction(BalanceOperationRequest request, Long accountNo,
                                            BalanceOperationType operationType, String resultStatus, String message,
                                            UUID userId) {
        ProcessedTransaction processed = ProcessedTransaction.builder()
                .id(UUID.randomUUID())
                .transactionId(request.transactionId())
                .sagaId(request.sagaId())
                .userId(userId)
                .accountNo(accountNo)
                .operationType(operationType)
                .amount(request.amount())
                .resultStatus(resultStatus)
                .resultMessage(message)
                .build();
        processedTransactionRepository.save(processed);
    }
}