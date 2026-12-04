package com.banking.transaction.saga;

import com.banking.transaction.entity.Transaction;
import com.banking.transaction.entity.TransactionOutbox;
import com.banking.transaction.model.OutboxStatus;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.repository.TransactionOutboxRepository;
import com.banking.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Background recovery jobs for reliability:
 * 1. Relays unsent transactional outbox messages left PENDING after a crash before Kafka send.
 * 2. Reaps transactions stuck in PENDING past the maximum SLA, releasing any held funds.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionRecoveryScheduler {

    private final TransactionOutboxRepository transactionOutboxRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionSagaOrchestrator sagaOrchestrator;

    @Value("${transaction.outbox.age-threshold-seconds:5}")
    private long outboxAgeThresholdSeconds = 5L;

    @Value("${transaction.reaper.stale-timeout-seconds:60}")
    private long staleTimeoutSeconds = 60L;

    @Scheduled(fixedDelayString = "${transaction.outbox.poll-ms:10000}")
    public void relayPendingOutbox() {
        Instant cutoff = Instant.now().minusSeconds(Math.max(1L, outboxAgeThresholdSeconds));
        List<TransactionOutbox> pending = transactionOutboxRepository
                .findTop50ByStatusAndNextAttemptAtBeforeOrderByCreatedAtAsc(OutboxStatus.PENDING, cutoff);
        for (TransactionOutbox outbox : pending) {
            try {
                sagaOrchestrator.retryOutboxEntry(outbox.getId());
            } catch (Exception ex) {
                log.error("[OutboxRelay] Failed processing outbox id={} txnId={}: {}",
                        outbox.getId(), outbox.getReferenceNo(), ex.getMessage(), ex);
            }
        }
    }

    @Scheduled(fixedDelayString = "${transaction.reaper.poll-ms:30000}")
    public void reapStalePendingTransactions() {
        Instant cutoff = Instant.now().minusSeconds(Math.max(20L, staleTimeoutSeconds));
        List<Transaction> stale = transactionRepository
                .findTop50ByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(TransactionStatus.PENDING, cutoff);
        for (Transaction txn : stale) {
            try {
                sagaOrchestrator.handleStalePendingTimeout(txn.getId());
            } catch (Exception ex) {
                log.error("[PendingReaper] Failed reaping stale transaction txnId={}: {}",
                        txn.getReferenceNo(), ex.getMessage(), ex);
            }
        }
    }
}
