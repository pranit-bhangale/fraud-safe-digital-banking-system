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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionSagaOrchestratorTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private SagaRepository sagaRepository;

    @Mock
    private TransactionOutboxRepository transactionOutboxRepository;

    @Mock
    private TransactionProducer transactionProducer;

    @Mock
    private UpdateBalance updateBalance;

    @InjectMocks
    private TransactionSagaOrchestrator orchestrator;

    @Test
    @DisplayName("Atomically persists Transaction and STARTED Saga together")
    void shouldPersistTransactionAndSagaTogether() {
        Transaction txn = Transaction.builder()
                .userId(UUID.randomUUID())
                .referenceNo("TXN-INIT-1")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("100.00"))
                .transactionDate(Instant.now())
                .build();

        when(transactionRepository.save(txn)).thenAnswer(inv -> {
            txn.setId(UUID.randomUUID());
            return txn;
        });
        when(sagaRepository.save(any(Saga.class))).thenAnswer(inv -> inv.getArgument(0));

        Transaction saved = orchestrator.persistTransactionAndSaga(txn);

        assertNotNull(saved.getId());
        verify(transactionRepository).save(txn);
        verify(sagaRepository).save(any(Saga.class));
    }

    @Test
    @DisplayName("Marks Transaction and Saga FAILED immediately and releases hold when Kafka publish fails")
    void shouldMarkFailedImmediatelyWhenKafkaPublishFails() {
        Transaction txn = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .referenceNo("TXN-KAFKA-DOWN")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("100.00"))
                .transactionDate(Instant.now())
                .build();

        Saga saga = Saga.builder()
                .id(UUID.randomUUID())
                .transaction(txn)
                .sagaState(SagaState.STARTED)
                .build();

        when(sagaRepository.findByTransaction(txn)).thenReturn(Optional.of(saga));
        when(sagaRepository.save(any(Saga.class))).thenAnswer(inv -> inv.getArgument(0));
        when(transactionOutboxRepository.findByTransactionId(txn.getId())).thenReturn(Optional.empty());
        when(transactionOutboxRepository.save(any(TransactionOutbox.class))).thenAnswer(inv -> inv.getArgument(0));
        when(transactionProducer.publishInitiatedPayment(eq("10000000000001"), any(Event.class)))
                .thenReturn(false);

        long startMs = System.currentTimeMillis();
        orchestrator.startSaga(txn);
        orchestrator.awaitCompletion(txn.getReferenceNo());
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertEquals(TransactionStatus.FAILED, txn.getStatus());
        assertNotNull(txn.getRejectionReasons());
        assertEquals(SagaState.FAILED, saga.getSagaState());
        assertNotNull(saga.getCompletedAt());
        verify(updateBalance).reserve(any(SagaContext.class));
        verify(updateBalance).releaseQuietly(any(SagaContext.class));
        assertTrue(elapsedMs < 2000, "awaitCompletion must return immediately instead of waiting for 15s timeout");
    }

    @Test
    @DisplayName("Fails immediately without invoking Kafka/Fraud when balance reserve fails")
    void shouldFailImmediatelyWhenReserveFails() {
        Transaction txn = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .referenceNo("TXN-NO-FUNDS")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("500.00"))
                .transactionDate(Instant.now())
                .build();

        Saga saga = Saga.builder()
                .id(UUID.randomUUID())
                .transaction(txn)
                .sagaState(SagaState.STARTED)
                .build();

        when(sagaRepository.findByTransaction(txn)).thenReturn(Optional.of(saga));
        doThrow(new UpdateBalanceException("Insufficient available balance to reserve"))
                .when(updateBalance).reserve(any(SagaContext.class));

        orchestrator.startSaga(txn);
        orchestrator.awaitCompletion(txn.getReferenceNo());

        assertEquals(TransactionStatus.FAILED, txn.getStatus());
        assertEquals(SagaState.FAILED, saga.getSagaState());
        verify(transactionProducer, never()).publishInitiatedPayment(any(), any());
    }

    @Test
    @DisplayName("Releases reserved balance when fraud detection rejects transaction")
    void shouldReleaseReservedFundsOnFraudRejection() {
        Transaction txn = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .referenceNo("TXN-FRAUD-1")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("200.00"))
                .transactionDate(Instant.now())
                .build();

        Saga saga = Saga.builder()
                .id(UUID.randomUUID())
                .transaction(txn)
                .sagaState(SagaState.FRAUD_CHECK)
                .build();

        when(transactionRepository.findByReferenceNo("TXN-FRAUD-1")).thenReturn(Optional.of(txn));
        when(sagaRepository.findByTransaction(txn)).thenReturn(Optional.of(saga));

        orchestrator.handleFraudRejected(Event.FraudEvent.builder()
                .txnId("TXN-FRAUD-1")
                .riskScore(80)
                .reasons(java.util.List.of("SENDER_ACCOUNT_VELOCITY_LOCK"))
                .build());

        verify(updateBalance).releaseQuietly(any(SagaContext.class));
        assertEquals(TransactionStatus.REJECTED_FRAUD, txn.getStatus());
        assertEquals(SagaState.ROLLED_BACK, saga.getSagaState());
    }

    @Test
    @DisplayName("Outbox relay republishes PENDING outbox record and marks it SENT")
    void shouldRetryPendingOutboxAndMarkSent() {
        UUID txnId = UUID.randomUUID();
        UUID outboxId = UUID.randomUUID();
        Transaction txn = Transaction.builder()
                .id(txnId)
                .userId(UUID.randomUUID())
                .referenceNo("TXN-OUTBOX-1")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("100.00"))
                .transactionDate(Instant.now())
                .build();
        Saga saga = Saga.builder()
                .id(UUID.randomUUID())
                .transaction(txn)
                .sagaState(SagaState.FRAUD_CHECK)
                .build();
        TransactionOutbox outbox = TransactionOutbox.builder()
                .id(outboxId)
                .transactionId(txnId)
                .referenceNo("TXN-OUTBOX-1")
                .aggregateKey("10000000000001")
                .eventType("PAYMENT_INITIATED")
                .payload("{}")
                .status(OutboxStatus.PENDING)
                .nextAttemptAt(Instant.now().minusSeconds(10))
                .build();

        when(transactionOutboxRepository.findById(outboxId)).thenReturn(Optional.of(outbox));
        when(transactionRepository.findById(txnId)).thenReturn(Optional.of(txn));
        when(sagaRepository.findByTransaction(txn)).thenReturn(Optional.of(saga));
        when(transactionProducer.publishInitiatedPayment(eq("10000000000001"), any(Event.class))).thenReturn(true);

        orchestrator.retryOutboxEntry(outboxId);

        assertEquals(OutboxStatus.SENT, outbox.getStatus());
        verify(transactionOutboxRepository).save(outbox);
    }

    @Test
    @DisplayName("Stuck-PENDING reaper releases held funds and marks timed out transaction FAILED")
    void shouldReapStalePendingTransactionAndReleaseHold() {
        UUID txnId = UUID.randomUUID();
        Transaction txn = Transaction.builder()
                .id(txnId)
                .userId(UUID.randomUUID())
                .referenceNo("TXN-STALE-1")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.PENDING)
                .amount(new BigDecimal("150.00"))
                .transactionDate(Instant.now().minusSeconds(120))
                .build();
        Saga saga = Saga.builder()
                .id(UUID.randomUUID())
                .transaction(txn)
                .sagaState(SagaState.FRAUD_CHECK)
                .build();

        when(transactionRepository.findById(txnId)).thenReturn(Optional.of(txn));
        when(sagaRepository.findByTransaction(txn)).thenReturn(Optional.of(saga));

        orchestrator.handleStalePendingTimeout(txnId);

        verify(updateBalance).releaseQuietly(any(SagaContext.class));
        assertEquals(TransactionStatus.FAILED, txn.getStatus());
        assertEquals(SagaState.FAILED, saga.getSagaState());
    }
}
