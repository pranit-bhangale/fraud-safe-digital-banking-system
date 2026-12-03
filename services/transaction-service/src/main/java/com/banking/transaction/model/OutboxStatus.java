package com.banking.transaction.model;

/**
 * Delivery status for transactional outbox records.
 */
public enum OutboxStatus {
    PENDING,
    SENT,
    FAILED
}
