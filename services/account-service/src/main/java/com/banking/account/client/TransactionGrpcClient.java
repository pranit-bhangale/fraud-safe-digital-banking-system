package com.banking.account.client;

import com.banking.account.dto.AccountDetail;
import com.banking.account.entity.Account;
import com.banking.account.exception.GrpcException;
import com.banking.account.security.ServiceAuthGrpcClientInterceptor;
import com.banking.security.service.ServiceAuthRestClientInterceptor;
import com.banking.transaction.grpc.CreateInitialTransactionRequest;
import com.banking.transaction.grpc.CreateInitialTransactionResponse;
import com.banking.transaction.grpc.GetUserTransactionHistoryRequest;
import com.banking.transaction.grpc.TransactionInformation;
import com.banking.transaction.grpc.TransactionServiceGrpc;
import com.google.protobuf.Timestamp;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class TransactionGrpcClient {

    private static final long TIMEOUT_SECONDS = 10;

    private final TransactionServiceGrpc.TransactionServiceBlockingStub stub;
    private final ExecutorService grpcExecutor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("grpc-client-", 0).factory()
    );

    public TransactionGrpcClient(GrpcChannelFactory factory) {
        this.stub = TransactionServiceGrpc.newBlockingStub(factory.createChannel("transaction-service"));
    }

    @PreDestroy
    void shutdown() {
        this.grpcExecutor.close();
    }

    @CircuitBreaker(name = "transactionService", fallbackMethod = "createInitialTransactionFallback")
    @Retry(name = "transactionService")
    @TimeLimiter(name = "transactionService")
    public CompletableFuture<CreateInitialTransactionResponse> createInitialTransaction(Account account) {
        final String inboundAuth = ServiceAuthRestClientInterceptor.resolveInboundAuthorization();
        return CompletableFuture.supplyAsync(() -> ServiceAuthGrpcClientInterceptor.runWithCapturedAuthorization(inboundAuth, () -> {
            CreateInitialTransactionRequest request = CreateInitialTransactionRequest.newBuilder()
                    .setUserId(account.getUserId().toString())
                    .setAccountNo(account.getAccountNo())
                    .setAccountType(account.getAccountType().name())
                    .setBalance(account.getBalance().toPlainString())
                    .setDescription("Initial account opening")
                    .setTransactionDate(toTimestamp(Instant.now()))
                    .build();
            try {
                return stubWithDeadline().createInitialTransaction(request);
            } catch (StatusRuntimeException e) {
                log.error("[GrpcClient:Transaction] createInitialTransaction failed for accountNo {}: status={}",
                        account.getAccountNo(), e.getStatus(), e);
                throw new GrpcException("Failed to create initial transaction: " + e.getMessage(), e);
            }
        }), this.grpcExecutor);
    }

    private static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    private TransactionServiceGrpc.TransactionServiceBlockingStub stubWithDeadline() {
        return stub.withDeadlineAfter(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @CircuitBreaker(name = "transactionService", fallbackMethod = "getTransactionHistoryFallback")
    @Retry(name = "transactionService")
    @TimeLimiter(name = "transactionService")
    public CompletableFuture<AccountDetail.PaginatedTransactionHistory> getTransactionHistory
            (UUID userId, String accountNo, int page, int size) {
        final String inboundAuth = ServiceAuthRestClientInterceptor.resolveInboundAuthorization();
        return CompletableFuture.supplyAsync(() -> ServiceAuthGrpcClientInterceptor.runWithCapturedAuthorization(inboundAuth, () -> {
            GetUserTransactionHistoryRequest request = GetUserTransactionHistoryRequest.newBuilder()
                    .setUserId(userId.toString())
                    .setAccountNo(accountNo)
                    .setPage(page)
                    .setSize(size)
                    .build();
            try {
                var response = stubWithDeadline().getUserTransactionHistory(request);
                List<AccountDetail.TransactionHistory> transactions = response
                        .getTransactionsList()
                        .stream()
                        .map(this::toHistory)
                        .toList();
                return AccountDetail.PaginatedTransactionHistory.builder()
                        .transactions(transactions)
                        .page(response.getPage())
                        .size(response.getSize())
                        .totalElements(response.getTotalElements())
                        .totalPages(response.getTotalPages())
                        .hasNext(response.getHasNext())
                        .hasPrevious(response.getHasPrevious())
                        .build();
            } catch (StatusRuntimeException e) {
                log.error("UserTransactionHistory failed: {}", e.getStatus(), e);
                throw new GrpcException("Failed to fetch transaction history: " + e.getMessage(), e);
            }
        }), this.grpcExecutor);
    }

    private AccountDetail.TransactionHistory toHistory(TransactionInformation t) {
        UUID txnId = null;
        if (t.getTransactionId() != null && !t.getTransactionId().isBlank()) {
            try {
                txnId = UUID.fromString(t.getTransactionId());
            } catch (IllegalArgumentException ignored) {
            }
        }
        BigDecimal amount = BigDecimal.ZERO;
        if (t.getAmount() != null && !t.getAmount().isBlank()) {
            try {
                amount = new BigDecimal(t.getAmount());
            } catch (Exception ignored) {
            }
        }
        BigDecimal balanceAfter = BigDecimal.ZERO;
        if (t.getBalanceAfter() != null && !t.getBalanceAfter().isBlank()) {
            try {
                balanceAfter = new BigDecimal(t.getBalanceAfter());
            } catch (Exception ignored) {
            }
        }
        Instant txnDate = t.hasTransactionDate() ? toInstant(t.getTransactionDate()) : Instant.now();

        return AccountDetail.TransactionHistory.builder()
                .transactionId(txnId)
                .referenceNo(t.getReferenceNo())
                .type(t.getType())
                .amount(amount)
                .balanceAfter(balanceAfter)
                .description(t.getDescription())
                .transactionDate(txnDate)
                .build();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private CompletableFuture<CreateInitialTransactionResponse> createInitialTransactionFallback(Account account, Exception ex) {
        log.warn("Circuit breaker fallback for createInitialTransaction: accountNo={}, error={}", account.getAccountNo(), ex.getMessage());
        return CompletableFuture.completedFuture(
                CreateInitialTransactionResponse.newBuilder()
                        .setSuccess(false)
                        .setMessage("Transaction service unavailable: " + ex.getMessage())
                        .build()
        );
    }

    private CompletableFuture<AccountDetail.PaginatedTransactionHistory> getTransactionHistoryFallback(UUID userId, String accountNo, int page, int size, Exception ex) {
        log.warn("Circuit breaker fallback for getTransactionHistory: userId={}, accountNo={}, error={}", userId, accountNo, ex.getMessage());
        return CompletableFuture.completedFuture(
                AccountDetail.PaginatedTransactionHistory.empty(page, size)
        );
    }
}