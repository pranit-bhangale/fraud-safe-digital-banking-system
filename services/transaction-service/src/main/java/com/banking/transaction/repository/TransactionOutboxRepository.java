package com.banking.transaction.repository;

import com.banking.transaction.entity.TransactionOutbox;
import com.banking.transaction.model.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionOutboxRepository extends JpaRepository<TransactionOutbox, UUID> {

    Optional<TransactionOutbox> findByTransactionId(UUID transactionId);

    List<TransactionOutbox> findTop50ByStatusAndNextAttemptAtBeforeOrderByCreatedAtAsc(
            OutboxStatus status, Instant cutoff
    );
}
