-- Transaction Service P1 Banking Fixes Migration (V2)

-- 1. Allow $0.00 OPENING transactions (e.g. SALARY accounts with min_opening_balance = 0.00)
ALTER TABLE transactions
    DROP CONSTRAINT IF EXISTS ck_transactions_amount_positive;

ALTER TABLE transactions
    ADD CONSTRAINT ck_transactions_amount_positive
        CHECK ((transaction_type = 'OPENING' AND amount >= 0) OR amount > 0);

-- 2. Support HTTP Idempotency-Key deduplication per user
ALTER TABLE transactions
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(100);

CREATE UNIQUE INDEX IF NOT EXISTS uq_transactions_user_idempotency
    ON transactions (user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- 3. Transactional Outbox for reliable async Kafka event delivery & crash recovery
CREATE TABLE IF NOT EXISTS transaction_outbox
(
    id              UUID                     NOT NULL,
    transaction_id  UUID                     NOT NULL,
    reference_no    VARCHAR(50)              NOT NULL,
    aggregate_key   VARCHAR(30)              NOT NULL,
    event_type      VARCHAR(50)              NOT NULL,
    payload         TEXT                     NOT NULL,
    status          VARCHAR(20)              NOT NULL,
    retry_count     INT                      NOT NULL DEFAULT 0,
    last_error      VARCHAR(500),
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,

    -- Audit fields
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT                   NOT NULL DEFAULT 0,

    CONSTRAINT pk_transaction_outbox PRIMARY KEY (id),
    CONSTRAINT uq_transaction_outbox_txn UNIQUE (transaction_id),
    CONSTRAINT fk_transaction_outbox_txn FOREIGN KEY (transaction_id) REFERENCES transactions (id) ON DELETE CASCADE,
    CONSTRAINT ck_transaction_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_transaction_outbox_status_next
    ON transaction_outbox (status, next_attempt_at);
