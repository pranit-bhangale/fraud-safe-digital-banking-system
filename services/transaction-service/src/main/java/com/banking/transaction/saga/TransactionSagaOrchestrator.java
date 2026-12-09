package com.banking.transaction.saga;

import com.banking.transaction.dto.SagaContext;
import com.banking.transaction.entity.Saga;
import com.banking.transaction.entity.Transaction;
import com.banking.transaction.entity.TransactionOutbox;
import com.banking.transaction.event.Event;
import com.banking.transaction.exception.UpdateBalanceException;
import com.banking.transaction.model.OutboxStatus;
import com.banking.transaction.model.SagaState;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import com.banking.transaction.producer.TransactionProducer;
import com.banking.transaction.repository.SagaRepository;
import com.banking.transaction.repository.TransactionOutboxRepository;
import com.banking.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Orchestrates the saga for transaction processing:
 * Step 1: Reserve sender funds (for DEBIT/WITHDRAWAL/TRANSFER) before calling Fraud Service.
 * Step 2: Persist Fraud outbox event and dispatch to Fraud Service.
 * Step 3: If Fraud rejects/errors or times out -> Release reservation and terminate without balance debit.
 * Step 4: If Fraud approves -> Execute balance debit/credit (consuming reserved hold) and refund on credit failure.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionSagaOrchestrator {

    private static final long DEFAULT_SAGA_WAIT_TIMEOUT_MS = 15_000L;
    private static final long POLL_INTERVAL_MS = 250L;
    private static final int MAX_OUTBOX_RETRIES = 5;

    private final TransactionRepository transactionRepository;
    private final SagaRepository sagaRepository;
    private final TransactionOutboxRepository transactionOutboxRepository;
    private final TransactionProducer transactionProducer;
    private final UpdateBalance updateBalance;
    private final ConcurrentHashMap<String, CompletableFuture<Void>> pendingCompletions = new ConcurrentHashMap<>();

    /**
     * Atomically persists both the initial PENDING Transaction and STARTED Saga
     * inside one short REQUIRES_NEW transaction, releasing the DB connection before remote/Kafka calls.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Transaction persistTransactionAndSaga(Transaction transaction) {
        Transaction saved = transactionRepository.save(transaction);
        Saga saga = Saga.builder()
                .transaction(saved)
                .sagaState(SagaState.STARTED)
                .build();
        sagaRepository.save(saga);
        return saved;
    }

    /**
     * Reserves outgoing funds (when applicable), records a transactional outbox entry,
     * and eagerly dispatches the transaction to the fraud-detection Kafka topic.
     * Any synchronous reserve or Kafka failure releases holds and marks Transaction/Saga FAILED immediately.
     */
    public void startSaga(Transaction transaction) {
        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseGet(() -> sagaRepository.save(Saga.builder()
                        .transaction(transaction)
                        .sagaState(SagaState.STARTED)
                        .build()));
        SagaContext context = SagaContext.fromTransactionAndSaga(transaction, saga);
        pendingCompletions.put(transaction.getReferenceNo(), new CompletableFuture<>());
        log.info("[Saga:Start] [TxnId={}] [SagaId={}] [Sender={}] [Type={}] [Amount={}] Initializing Saga",
                transaction.getReferenceNo(), saga.getId(), transaction.getAccountNo(),
                transaction.getType(), transaction.getAmount());

        boolean debitRequired = isDebitOperation(transaction.getType());
        if (debitRequired) {
            try {
                updateBalance.reserve(context);
                saga.setSagaState(SagaState.RESERVED);
                saga = sagaRepository.save(saga);
            } catch (UpdateBalanceException ex) {
                signalCompletion(transaction.getReferenceNo());
                markTransactionAndSagaFailed(transaction, saga, ex.getMessage());
                return;
            }
        }

        saga.setSagaState(SagaState.FRAUD_CHECK);
        saga = sagaRepository.save(saga);

        Event event = buildPaymentInitiatedEvent(context);
        TransactionOutbox outbox = enqueueOutboxEvent(transaction, event);

        if (transactionProducer.publishInitiatedPayment(String.valueOf(context.senderAccountNo()), event)) {
            log.info("Submitted transaction to fraud detection service: txnId={}, sender={}, amount={}",
                    context.referenceNo(), context.senderAccountNo(), context.amount());
            markOutboxSent(outbox);
        } else {
            markOutboxFailed(outbox, "FRAUD_BROKER_UNAVAILABLE");
            if (debitRequired) {
                updateBalance.releaseQuietly(context);
            }
            signalCompletion(transaction.getReferenceNo());
            markTransactionAndSagaFailed(transaction, saga,
                    "FRAUD_BROKER_UNAVAILABLE: Unable to publish transaction event to fraud detection");
        }
    }

    public Event buildPaymentInitiatedEvent(SagaContext context) {
        String senderStr = String.valueOf(context.senderAccountNo());
        String receiverStr = context.receiverAccountNo() != null
                ? String.valueOf(context.receiverAccountNo())
                : "N/A";
        return Event.builder()
                .request(Event.PaymentRequest.builder()
                        .txnId(context.referenceNo())
                        .senderAccountNo(senderStr)
                        .receiverAccountNo(receiverStr)
                        .amount(context.amount())
                        .accountType(context.accountType())
                        .transactionType(context.transactionType() != null ? context.transactionType().name() : null)
                        .build())
                .build();
    }

    private TransactionOutbox enqueueOutboxEvent(Transaction transaction, Event event) {
        if (transactionOutboxRepository == null || transaction.getId() == null) {
            return null;
        }
        return transactionOutboxRepository.findByTransactionId(transaction.getId())
                .orElseGet(() -> transactionOutboxRepository.save(TransactionOutbox.builder()
                        .transactionId(transaction.getId())
                        .referenceNo(transaction.getReferenceNo())
                        .aggregateKey(String.valueOf(transaction.getAccountNo()))
                        .eventType("PAYMENT_INITIATED")
                        .payload(serializeOutboxPayload(event))
                        .status(OutboxStatus.PENDING)
                        .retryCount(0)
                        .nextAttemptAt(Instant.now())
                        .build()));
    }

    private String serializeOutboxPayload(Event event) {
        Event.PaymentRequest req = event != null ? event.request() : null;
        if (req == null) {
            return "{}";
        }
        return "{\"txnId\":\"" + req.txnId()
                + "\",\"senderAccountNo\":\"" + req.senderAccountNo()
                + "\",\"receiverAccountNo\":\"" + req.receiverAccountNo()
                + "\",\"amount\":" + req.amount()
                + ",\"accountType\":\"" + req.accountType()
                + "\",\"transactionType\":\"" + req.transactionType() + "\"}";
    }

    private void markOutboxSent(TransactionOutbox outbox) {
        if (transactionOutboxRepository == null || outbox == null) {
            return;
        }
        outbox.setStatus(OutboxStatus.SENT);
        outbox.setLastError(null);
        transactionOutboxRepository.save(outbox);
    }

    private void markOutboxFailed(TransactionOutbox outbox, String reason) {
        if (transactionOutboxRepository == null || outbox == null) {
            return;
        }
        outbox.setStatus(OutboxStatus.FAILED);
        outbox.setLastError(truncateReason(reason));
        transactionOutboxRepository.save(outbox);
    }

    private void markOutboxSentByTransactionId(UUID transactionId) {
        if (transactionOutboxRepository == null || transactionId == null) {
            return;
        }
        transactionOutboxRepository.findByTransactionId(transactionId).ifPresent(outbox -> {
            if (outbox.getStatus() == OutboxStatus.PENDING) {
                markOutboxSent(outbox);
            }
        });
    }

    private void markOutboxFailedByTransactionId(UUID transactionId, String reason) {
        if (transactionOutboxRepository == null || transactionId == null) {
            return;
        }
        transactionOutboxRepository.findByTransactionId(transactionId).ifPresent(outbox -> {
            if (outbox.getStatus() == OutboxStatus.PENDING) {
                markOutboxFailed(outbox, reason);
            }
        });
    }

    private void markTransactionAndSagaFailed(Transaction transaction, Saga saga, String reason) {
        transaction.setStatus(TransactionStatus.FAILED);
        transaction.setRejectionReasons(truncateReason(reason));
        transactionRepository.save(transaction);

        if (saga != null) {
            saga.setSagaState(SagaState.FAILED);
            saga.setErrorMessage(reason);
            saga.setCompletedAt(Instant.now());
            sagaRepository.save(saga);
        }
    }

    private static boolean isDebitOperation(TransactionType type) {
        return type == TransactionType.TRANSFER
                || type == TransactionType.DEBIT
                || type == TransactionType.WITHDRAWAL;
    }

    private static String truncateReason(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() > 500 ? reason.substring(0, 500) : reason;
    }

    /**
     * Looks up the Saga record associated with a transaction.
     */
    @Transactional(readOnly = true)
    public Optional<Saga> findSaga(Transaction transaction) {
        if (transaction == null) {
            return Optional.empty();
        }
        return sagaRepository.findByTransaction(transaction);
    }

    /**
     * Waits up to the default timeout for the Saga to reach a terminal state,
     * waking immediately on local completion signal and falling back to short DB polling
     * in case another instance processed the Kafka acknowledgement.
     */
    public void awaitCompletion(String referenceNo) {
        CompletableFuture<Void> future = pendingCompletions.get(referenceNo);
        if (future == null) return;
        long deadlineMs = System.currentTimeMillis() + DEFAULT_SAGA_WAIT_TIMEOUT_MS;
        try {
            while (System.currentTimeMillis() < deadlineMs) {
                long remainingMs = Math.max(1L, deadlineMs - System.currentTimeMillis());
                long sliceMs = Math.min(POLL_INTERVAL_MS, remainingMs);
                try {
                    future.get(sliceMs, TimeUnit.MILLISECONDS);
                    return;
                } catch (TimeoutException ignored) {
                    if (isTerminalInDatabase(referenceNo)) {
                        return;
                    }
                }
            }
            log.warn("[Saga:Await] [TxnId={}] Timed out after {}ms waiting for Saga completion", referenceNo, DEFAULT_SAGA_WAIT_TIMEOUT_MS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("[Saga:Await] [TxnId={}] Interrupted while waiting for Saga completion", referenceNo);
        } catch (ExecutionException ex) {
            log.warn("[Saga:Await] [TxnId={}] Error while awaiting Saga completion: {}", referenceNo, ex.getMessage());
        } finally {
            pendingCompletions.remove(referenceNo, future);
        }
    }

    private boolean isTerminalInDatabase(String referenceNo) {
        return transactionRepository.findByReferenceNo(referenceNo)
                .map(t -> t.getStatus() == TransactionStatus.COMPLETED
                        || t.getStatus() == TransactionStatus.REJECTED_FRAUD
                        || t.getStatus() == TransactionStatus.FAILED)
                .orElse(false);
    }

    /**
     * Signals any waiting request thread that the Saga has reached a committed terminal state.
     */
    public void signalCompletion(String referenceNo) {
        if (referenceNo == null) return;
        CompletableFuture<Void> future = pendingCompletions.remove(referenceNo);
        if (future != null) future.complete(null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudApproved(Event.PaymentApproved approved) {
        String txnId = approved.txnId();
        log.info("[Saga:FraudApproved] [TxnId={}] [RiskScore={}] Fraud evaluation approved, proceeding to balance updates", txnId, approved.riskScore());
        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));
        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));
        if (!isAwaitingFraudResult(saga.getSagaState())) {
            log.warn("[Saga:FraudApproved] [TxnId={}] Invalid saga state: expected FRAUD_CHECK/RESERVED but found {}", txnId, saga.getSagaState());
            return;
        }
        markOutboxSentByTransactionId(transaction.getId());
        SagaContext context = SagaContext.fromTransactionAndSaga(transaction, saga);
        transaction.setFraudScore(approved.riskScore());
        executeUpdateBalanceStep(context, transaction, saga);
    }

    private static boolean isAwaitingFraudResult(SagaState state) {
        return state == SagaState.FRAUD_CHECK || state == SagaState.RESERVED;
    }

    private void executeUpdateBalanceStep(SagaContext context, Transaction transaction, Saga saga) {
        try {
            log.info("Updating balances for txnId={}, sagaId={}", context.referenceNo(), saga.getId());
            // UpdateBalance.execute() handles release/compensation internally on failure
            BigDecimal balanceAfter = updateBalance.execute(context);
            updateSagaState(saga);
            completeSaga(transaction, saga, balanceAfter);
        } catch (UpdateBalanceException e) {
            log.error("Balance update failed for txnId={}: {}", context.referenceNo(), e.getMessage(), e);
            markTransactionAndSagaFailed(transaction, saga, e.getMessage());
        }
    }

    private void updateSagaState(Saga saga) {
        saga.setSagaState(SagaState.BALANCE_UPDATED);
        sagaRepository.save(saga);
    }

    private void completeSaga(Transaction transaction, Saga saga, BigDecimal balanceAfter) {
        transaction.setStatus(TransactionStatus.COMPLETED);
        if (balanceAfter != null) {
            transaction.setBalanceAfter(balanceAfter);
        }
        transactionRepository.save(transaction);

        saga.setSagaState(SagaState.COMPLETED);
        saga.setCompletedAt(Instant.now());
        sagaRepository.save(saga);

        log.info("Saga completed successfully: txnId={}, sagaId={}, balanceAfter={}",
                transaction.getReferenceNo(), saga.getId(), transaction.getBalanceAfter());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudRejected(Event.FraudEvent fraud) {
        String txnId = fraud.txnId();
        log.warn("[Saga:FraudRejected] [TxnId={}] [RiskScore={}] Fraud rejected, releasing hold and terminating transaction",
                txnId, fraud.riskScore());

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        if (!isAwaitingFraudResult(saga.getSagaState())) {
            log.warn("[Saga:FraudRejected] [TxnId={}] Invalid saga state: expected FRAUD_CHECK/RESERVED but found {}",
                    txnId, saga.getSagaState());
            return;
        }

        markOutboxSentByTransactionId(transaction.getId());
        if (isDebitOperation(transaction.getType())) {
            updateBalance.releaseQuietly(SagaContext.fromTransactionAndSaga(transaction, saga));
        }

        String rejectionReason = fraud.reasons() != null ? String.join(", ", fraud.reasons()) : "FRAUD_REJECTED";
        transaction.setFraudScore(fraud.riskScore());
        transaction.setRejectionReasons(truncateReason(rejectionReason));
        transaction.setStatus(TransactionStatus.REJECTED_FRAUD);
        transactionRepository.save(transaction);

        saga.setSagaState(SagaState.ROLLED_BACK);
        saga.setErrorMessage(rejectionReason);
        saga.setCompletedAt(Instant.now());
        sagaRepository.save(saga);

        log.info("[Saga:FraudRejected] [TxnId={}] [SagaId={}] Saga closed cleanly. Reserved funds released.",
                txnId, saga.getId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudError(String txnId, String errorReason) {
        log.error("[Saga:FraudError] [TxnId={}] Fraud evaluation error encountered: {}", txnId, errorReason);

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        if (saga.isTerminalState()) {
            log.info("[Saga:FraudError] [TxnId={}] Saga already in terminal state {}, skipping", txnId, saga.getSagaState());
            return;
        }

        if (isDebitOperation(transaction.getType()) && isAwaitingFraudResult(saga.getSagaState())) {
            updateBalance.releaseQuietly(SagaContext.fromTransactionAndSaga(transaction, saga));
        }
        markOutboxFailedByTransactionId(transaction.getId(), errorReason);
        markTransactionAndSagaFailed(transaction, saga, "FRAUD_CHECK_ERROR: " + errorReason);
    }

    /**
     * Retries an unsent outbox entry left PENDING after a crash before broker confirmation.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void retryOutboxEntry(UUID outboxId) {
        if (transactionOutboxRepository == null || outboxId == null) {
            return;
        }
        TransactionOutbox outbox = transactionOutboxRepository.findById(outboxId).orElse(null);
        if (outbox == null || outbox.getStatus() != OutboxStatus.PENDING) {
            return;
        }
        Transaction transaction = transactionRepository.findById(outbox.getTransactionId()).orElse(null);
        if (transaction == null || transaction.getStatus() != TransactionStatus.PENDING) {
            markOutboxSent(outbox);
            return;
        }
        Saga saga = sagaRepository.findByTransaction(transaction).orElse(null);
        if (saga != null && saga.isTerminalState()) {
            markOutboxFailed(outbox, "Saga already finalized");
            return;
        }

        SagaContext context = saga != null
                ? SagaContext.fromTransactionAndSaga(transaction, saga)
                : SagaContext.builder()
                        .sagaId(transaction.getId())
                        .transactionId(transaction.getId())
                        .referenceNo(transaction.getReferenceNo())
                        .userId(transaction.getUserId())
                        .senderAccountNo(transaction.getAccountNo())
                        .receiverAccountNo(transaction.getReceiverAccountNo())
                        .transactionType(transaction.getType())
                        .amount(transaction.getAmount())
                        .accountType(transaction.getAccountType())
                        .description(transaction.getDescription())
                        .build();

        Event event = buildPaymentInitiatedEvent(context);
        if (transactionProducer.publishInitiatedPayment(String.valueOf(context.senderAccountNo()), event)) {
            log.info("[OutboxRelay] [TxnId={}] Dispatched pending outbox event successfully", transaction.getReferenceNo());
            markOutboxSent(outbox);
            return;
        }

        int nextRetryCount = outbox.getRetryCount() + 1;
        outbox.setRetryCount(nextRetryCount);
        outbox.setLastError("Kafka publish failed on retry " + nextRetryCount);
        if (nextRetryCount >= MAX_OUTBOX_RETRIES) {
            markOutboxFailed(outbox, "OUTBOX_DELIVERY_EXHAUSTED");
            if (isDebitOperation(transaction.getType()) && saga != null && isAwaitingFraudResult(saga.getSagaState())) {
                updateBalance.releaseQuietly(context);
            }
            markTransactionAndSagaFailed(transaction, saga,
                    "FRAUD_BROKER_UNAVAILABLE: Outbox retries exhausted");
            signalCompletion(transaction.getReferenceNo());
        } else {
            outbox.setNextAttemptAt(Instant.now().plusSeconds(10));
            transactionOutboxRepository.save(outbox);
        }
    }

    /**
     * Reaps transactions stuck in PENDING past the maximum SLA and releases any held funds.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleStalePendingTimeout(UUID transactionId) {
        if (transactionId == null) {
            return;
        }
        Transaction transaction = transactionRepository.findById(transactionId).orElse(null);
        if (transaction == null || transaction.getStatus() != TransactionStatus.PENDING) {
            return;
        }
        Saga saga = sagaRepository.findByTransaction(transaction).orElse(null);
        if (saga != null && saga.isTerminalState()) {
            transaction.setStatus(saga.getSagaState() == SagaState.ROLLED_BACK
                    ? TransactionStatus.REJECTED_FRAUD
                    : TransactionStatus.FAILED);
            transaction.setRejectionReasons(truncateReason(saga.getErrorMessage()));
            transactionRepository.save(transaction);
            signalCompletion(transaction.getReferenceNo());
            return;
        }

        if (isDebitOperation(transaction.getType()) && saga != null && isAwaitingFraudResult(saga.getSagaState())) {
            updateBalance.releaseQuietly(SagaContext.fromTransactionAndSaga(transaction, saga));
        }
        markOutboxFailedByTransactionId(transaction.getId(), "TRANSACTION_TIMEOUT");
        markTransactionAndSagaFailed(transaction, saga,
                "TRANSACTION_TIMEOUT: Exceeded maximum pending SLA waiting for fraud evaluation");
        signalCompletion(transaction.getReferenceNo());
        log.warn("[PendingReaper] [TxnId={}] Marked stale PENDING transaction FAILED and released any holds",
                transaction.getReferenceNo());
    }
}
