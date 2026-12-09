package com.banking.transaction.consumer;

import com.banking.transaction.entity.Transaction;
import com.banking.transaction.event.Event;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.repository.TransactionRepository;
import com.banking.transaction.saga.TransactionSagaOrchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;

import java.util.Optional;
import java.util.function.Consumer;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class TransactionFraudAckConsumer {

    public static final String HEADER_FRAUD_STATUS = "fraud-status";
    public static final String HEADER_LEGACY_FRAUD_STATUS = "X-Fraud-Status";
    public static final String HEADER_TXN_ID = "txn-id";
    public static final String HEADER_LEGACY_TXN_ID = "X-Txn-Id";

    private final TransactionRepository transactionRepository;
    private final TransactionSagaOrchestrator sagaOrchestrator;

    @Bean
    public Consumer<Message<Event>> fraudAckConsumer() {
        return message -> {
            if (message == null) return;
            Event event = message.getPayload();
            String txnId = extractTxnId(message, event);
            if (txnId == null || txnId.isBlank() || "unknown".equalsIgnoreCase(txnId)) {
                log.warn("[KafkaConsumer:fraudAck] Discarding message: missing or invalid transaction ID");
                return;
            }
            Optional<Transaction> optionalTxn = this.transactionRepository.findByReferenceNo(txnId);
            if (optionalTxn.isEmpty()) {
                log.warn("[KafkaConsumer:fraudAck] [TxnId={}] Received ACK for unknown transaction reference", txnId);
                return;
            }
            Transaction transaction = optionalTxn.get();
            if (transaction.getStatus() == TransactionStatus.COMPLETED ||
                    transaction.getStatus() == TransactionStatus.REJECTED_FRAUD ||
                    transaction.getStatus() == TransactionStatus.FAILED) {
                log.info("[KafkaConsumer:fraudAck] [TxnId={}] [Status={}] Transaction already finalized, skipping",
                        txnId, transaction.getStatus());
                this.sagaOrchestrator.signalCompletion(txnId);
                return;
            }
            String fraudStatus = resolveHeader(message, HEADER_FRAUD_STATUS, HEADER_LEGACY_FRAUD_STATUS);
            try {
                if ("ERROR".equalsIgnoreCase(fraudStatus)) {
                    String reason = event != null && event.event() != null && event.event().reasons() != null
                            ? String.join(", ", event.event().reasons())
                            : "FRAUD_CHECK_ERROR";
                    this.sagaOrchestrator.handleFraudError(transaction.getReferenceNo(), reason);
                } else if (event != null && event.approved() != null) {
                    log.info("[KafkaConsumer:fraudAck] [TxnId={}] [RiskScore={}] Routing to Saga: Fraud Approved",
                            txnId, event.approved().riskScore());
                    this.sagaOrchestrator.handleFraudApproved(event.approved());
                } else if (event != null && event.event() != null) {
                    log.warn("[KafkaConsumer:fraudAck] [TxnId={}] [RiskScore={}] Routing to Saga: Fraud Rejected",
                            txnId, event.event().riskScore());
                    this.sagaOrchestrator.handleFraudRejected(event.event());
                } else {
                    handleUnknownOrError(transaction, fraudStatus);
                }
            } finally {
                this.sagaOrchestrator.signalCompletion(txnId);
            }
        };
    }

    private String extractTxnId(Message<Event> message, Event event) {
        if (event != null && event.approved() != null && event.approved().txnId() != null) {
            return event.approved().txnId();
        }
        if (event != null && event.event() != null && event.event().txnId() != null) {
            return event.event().txnId();
        }
        return resolveHeader(message, HEADER_TXN_ID, HEADER_LEGACY_TXN_ID);
    }

    private String resolveHeader(Message<Event> message, String primaryKey, String fallbackKey) {
        Object value = message.getHeaders().get(primaryKey);
        if (value == null) {
            value = message.getHeaders().get(fallbackKey);
        }
        return value != null ? value.toString() : null;
    }

    private void handleUnknownOrError(Transaction transaction, String fraudStatus) {
        String errorReason = "ERROR".equalsIgnoreCase(fraudStatus) ? "FRAUD_CHECK_ERROR" : "UNKNOWN_EVALUATION_RESULT";
        this.sagaOrchestrator.handleFraudError(transaction.getReferenceNo(), errorReason);
    }
}