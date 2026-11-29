package com.banking.transaction.saga;

import com.banking.transaction.entity.Saga;
import com.banking.transaction.entity.Transaction;
import com.banking.transaction.event.Event;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.producer.TransactionProducer;
import com.banking.transaction.repository.SagaRepository;
import com.banking.transaction.repository.TransactionRepository;
import com.banking.transaction.saga.step.UpdateBalanceStep;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Orchestrates the saga for transaction processing with FRAUD DETECTION RUNNING FIRST.
 * Step 1: Submit transaction to Fraud Service before locking or touching any account balances.
 * Step 2: If Fraud rejects -> Terminate immediately as REJECTED_FRAUD (zero balance impact).
 * Step 3: If Fraud approves -> Forward balance operations (debit sender, credit receiver).
 * Step 4: If receiver credit fails -> Compensating rollback (refund sender).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionSagaOrchestrator {

    private final TransactionRepository transactionRepository;
    private final SagaRepository sagaRepository;
    private final TransactionProducer transactionProducer;
    private final UpdateBalanceStep updateBalanceStep;

    /**
     * Starts the saga for a new transaction.
     * Fraud detection runs FIRST - no balance is reserved yet.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void startSaga(Transaction transaction) {
        Saga saga = Saga.builder()
                .transaction(transaction)
                .sagaState(SagaState.FRAUD_CHECK)
                .build();
        saga = sagaRepository.save(saga);
        SagaContext context = SagaContext.fromTransactionAndSaga(transaction, saga);

        log.info("[Saga:Start] [TxnId={}] [SagaId={}] [Sender={}] [Amount={}] Initializing Saga with Fraud detection first",
                transaction.getReferenceNo(), saga.getId(), transaction.getAccountNo(), transaction.getAmount());

        submitToFraudService(context);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudApproved(Event.PaymentApproved approved) {
        String txnId = approved.txnId();
        log.info("[Saga:FraudApproved] [TxnId={}] [RiskScore={}] Fraud evaluation approved, proceeding to balance updates",
                txnId, approved.riskScore());

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        if (!SagaState.FRAUD_CHECK.equals(saga.getSagaState())) {
            log.warn("[Saga:FraudApproved] [TxnId={}] Invalid saga state: expected FRAUD_CHECK but found {}",
                    txnId, saga.getSagaState());
            return;
        }

        SagaContext context = SagaContext.fromTransactionAndSaga(transaction, saga);
        transaction.setFraudScore(approved.riskScore());

        executeUpdateBalanceStep(context, saga, approved);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudRejected(Event.FraudEvent fraud) {
        String txnId = fraud.txnId();
        log.warn("[Saga:FraudRejected] [TxnId={}] [RiskScore={}] Fraud rejected, terminating transaction without balance deduction",
                txnId, fraud.riskScore());

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        if (!SagaState.FRAUD_CHECK.equals(saga.getSagaState())) {
            log.warn("[Saga:FraudRejected] [TxnId={}] Invalid saga state: expected FRAUD_CHECK but found {}",
                    txnId, saga.getSagaState());
            return;
        }

        String rejectionReason = fraud.reasons() != null ? String.join(", ", fraud.reasons()) : "FRAUD_REJECTED";
        transaction.setFraudScore(fraud.riskScore());
        transaction.setRejectionReasons(rejectionReason);
        transaction.setStatus(TransactionStatus.REJECTED_FRAUD);
        transactionRepository.save(transaction);

        saga.setSagaState(SagaState.ROLLED_BACK);
        saga.setErrorMessage(rejectionReason);
        saga.setCompletedAt(Instant.now());
        sagaRepository.save(saga);

        log.info("[Saga:FraudRejected] [TxnId={}] [SagaId={}] Saga closed cleanly. Zero balance impact.",
                txnId, saga.getId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleFraudError(String txnId, String errorReason) {
        log.error("[Saga:FraudError] [TxnId={}] Fraud evaluation error encountered: {}", txnId, errorReason);

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        transaction.setRejectionReasons("FRAUD_CHECK_ERROR: " + errorReason);
        transaction.setStatus(TransactionStatus.FAILED);
        transactionRepository.save(transaction);

        saga.setSagaState(SagaState.FAILED);
        saga.setErrorMessage("FRAUD_CHECK_ERROR: " + errorReason);
        saga.setCompletedAt(Instant.now());
        sagaRepository.save(saga);
    }

        Transaction transaction = transactionRepository.findByReferenceNo(txnId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + txnId));

        Saga saga = sagaRepository.findByTransaction(transaction)
                .orElseThrow(() -> new IllegalStateException("Saga not found for txnId: " + txnId));

        transaction.setRejectionReasons("FRAUD_CHECK_ERROR: " + errorReason);
        transaction.setStatus(TransactionStatus.FAILED);
        transactionRepository.save(transaction);

        saga.setSagaState(SagaState.FAILED);
        saga.setErrorMessage("FRAUD_CHECK_ERROR: " + errorReason);
        saga.setCompletedAt(Instant.now());
        sagaRepository.save(saga);
    }

    private void executeUpdateBalanceStep(SagaContext context, Saga saga, Event.PaymentApproved approved) {
        Transaction transaction = transactionRepository.findByReferenceNo(context.referenceNo()).orElseThrow();
        try {
            log.info("Updating balances for txnId={}, sagaId={}", context.referenceNo(), saga.getId());
            BigDecimal balanceAfter = updateBalanceStep.execute(context, approved);

            updateSagaState(saga, SagaState.BALANCE_UPDATED);
            completeSaga(transaction, saga, balanceAfter);
        } catch (Exception e) {
            log.error("Update balance step failed for txnId={}: {}", context.referenceNo(), e.getMessage(), e);

            saga.setSagaState(SagaState.FAILED);
            saga.setErrorMessage(e.getMessage());
            saga.setCompletedAt(Instant.now());
            sagaRepository.save(saga);

            transaction.setStatus(TransactionStatus.FAILED);
            transaction.setRejectionReasons(e.getMessage());
            transactionRepository.save(transaction);
        }
    }

    private void updateSagaState(Saga saga, SagaState newState) {
        saga.setSagaState(newState);
        sagaRepository.save(saga);
    }

    private void submitToFraudService(SagaContext context) {
        Event event = Event.builder()
                .request(Event.PaymentRequest.builder()
                        .txnId(context.referenceNo())
                        .senderAccountNo(context.senderAccountNo())
                        .receiverAccountNo(context.receiverAccountNo() != null ? context.receiverAccountNo() : "N/A")
                        .amount(context.amount())
                        .accountType(context.accountType())
                        .createdAtMs(System.currentTimeMillis())
                        .build())
                .build();

        transactionProducer.publishInitiatedPayment(context.senderAccountNo(), event);
        log.info("Submitted transaction to fraud detection service: txnId={}, sender={}, amount={}",
                context.referenceNo(), context.senderAccountNo(), context.amount());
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
}
