package com.banking.transaction.repository;

import com.banking.transaction.entity.Transaction;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByReferenceNo(String referenceNo);

    Optional<Transaction> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
            WHERE t.accountNo = :accountNo
              AND t.transactionDate >= :since
              AND t.type IN :types
              AND t.status IN :statuses
            """)
    BigDecimal sumOutgoingAmountSince(
            @Param("accountNo") Long accountNo,
            @Param("since") Instant since,
            @Param("types") Collection<TransactionType> types,
            @Param("statuses") Collection<TransactionStatus> statuses
    );

    List<Transaction> findTop50ByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            TransactionStatus status, Instant cutoff
    );

    @Query("""
            SELECT t FROM Transaction t
            WHERE t.accountNo = :accountNo OR t.receiverAccountNo = :accountNo
            ORDER BY t.transactionDate DESC
            """)
    Page<Transaction> findAccountLedger(@Param("accountNo") Long accountNo, Pageable pageable);

    Optional<Transaction> findFirstByAccountNoAndType(Long accountNo, TransactionType type);
}
