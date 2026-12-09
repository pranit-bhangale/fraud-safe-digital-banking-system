-- Transaction Service Consolidated Initial Schema (V1)

-- 1. Financial Transactions Ledger
CREATE TABLE IF NOT EXISTS transactions
(
    id                  UUID                     NOT NULL,
    user_id             UUID                     NOT NULL,
    reference_no        VARCHAR(50)              NOT NULL,
    account_no          BIGINT                   NOT NULL,
    receiver_account_no BIGINT,
    transaction_type    VARCHAR(20)              NOT NULL,
    status              VARCHAR(30)              NOT NULL DEFAULT 'INITIATED',
    account_type        VARCHAR(20)              DEFAULT 'SAVINGS',
    amount              NUMERIC(19, 2)           NOT NULL,
    balance_after       NUMERIC(19, 2),
    fraud_score         INT                      DEFAULT 0,
    rejection_reasons   VARCHAR(500),
    description         VARCHAR(500),
    transaction_date    TIMESTAMP WITH TIME ZONE NOT NULL,

    -- Saga fields
    saga_id             UUID,
    saga_step           INT                      DEFAULT 0,
    saga_state          VARCHAR(30),

    -- Audit fields
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by          UUID,
    updated_by          UUID,
    version             BIGINT                   NOT NULL DEFAULT 0,

    CONSTRAINT pk_transactions
        PRIMARY KEY (id),

    CONSTRAINT uq_transactions_reference_no
        UNIQUE (reference_no),

    CONSTRAINT ck_transactions_user_id_not_null
        CHECK (user_id IS NOT NULL),

    CONSTRAINT ck_transactions_reference_no_not_blank
        CHECK (length(btrim(reference_no)) > 0),

    CONSTRAINT ck_transactions_account_no_14_digits
        CHECK (account_no BETWEEN 10000000000000 AND 99999999999999),

    CONSTRAINT ck_transactions_receiver_account_no_14_digits
        CHECK (receiver_account_no IS NULL OR receiver_account_no BETWEEN 10000000000000 AND 99999999999999),

    CONSTRAINT ck_transactions_type
        CHECK (transaction_type IN (
            'CREDIT',
            'DEBIT',
            'WITHDRAWAL',
            'DEPOSIT',
            'TRANSFER',
            'OPENING'
        )),

    CONSTRAINT ck_transactions_status
        CHECK (status IN (
            'INITIATED',
            'PENDING',
            'COMPLETED',
            'REJECTED_FRAUD',
            'FAILED'
        )),

    CONSTRAINT ck_transactions_amount_positive
        CHECK (amount > 0),

    CONSTRAINT ck_transactions_balance_after_non_negative
        CHECK (balance_after IS NULL OR balance_after >= 0),

    CONSTRAINT ck_transactions_version_non_negative
        CHECK (version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_transactions_user_id
    ON transactions(user_id);

CREATE INDEX IF NOT EXISTS idx_transactions_account_no
    ON transactions(account_no);

CREATE INDEX IF NOT EXISTS idx_transactions_receiver_account_no
    ON transactions(receiver_account_no);

CREATE INDEX IF NOT EXISTS idx_transactions_status
    ON transactions(status);

CREATE INDEX IF NOT EXISTS idx_transactions_type
    ON transactions(transaction_type);

CREATE INDEX IF NOT EXISTS idx_transactions_transaction_date
    ON transactions(transaction_date);

CREATE INDEX IF NOT EXISTS idx_transactions_created_at
    ON transactions(created_at);

CREATE INDEX IF NOT EXISTS idx_transactions_created_by
    ON transactions(created_by);

CREATE INDEX IF NOT EXISTS idx_transactions_user_date
    ON transactions(user_id, transaction_date DESC);

CREATE INDEX IF NOT EXISTS idx_transactions_account_date
    ON transactions(account_no, transaction_date DESC);

CREATE INDEX IF NOT EXISTS idx_transactions_saga_id
    ON transactions(saga_id);

CREATE INDEX IF NOT EXISTS idx_transactions_saga_state
    ON transactions(saga_state);

COMMENT ON TABLE transactions
    IS 'Stores financial transactions performed on customer bank accounts';
COMMENT ON COLUMN transactions.id
    IS 'Primary key generated as UUID';
COMMENT ON COLUMN transactions.user_id
    IS 'References the user who owns the transaction account';
COMMENT ON COLUMN transactions.reference_no
    IS 'Unique reference number identifying the transaction';
COMMENT ON COLUMN transactions.account_no
    IS 'References the sender bank account associated with the transaction';
COMMENT ON COLUMN transactions.receiver_account_no
    IS 'References the beneficiary/receiver bank account for transfers';
COMMENT ON COLUMN transactions.transaction_type
    IS 'Type of financial transaction: CREDIT, DEBIT, WITHDRAWAL, DEPOSIT, TRANSFER or OPENING';
COMMENT ON COLUMN transactions.status
    IS 'Current lifecycle state: INITIATED, PENDING, COMPLETED, REJECTED_FRAUD or FAILED';
COMMENT ON COLUMN transactions.account_type
    IS 'Account category: SAVINGS, CURRENT, CHECKING, etc.';
COMMENT ON COLUMN transactions.amount
    IS 'Transaction amount with precision of 19 digits and 2 decimal places';
COMMENT ON COLUMN transactions.balance_after
    IS 'Account balance immediately after the transaction';
COMMENT ON COLUMN transactions.fraud_score
    IS 'Security risk score assigned by the fraud detection service';
COMMENT ON COLUMN transactions.rejection_reasons
    IS 'Security check failure reasons if transaction was blocked or rejected';
COMMENT ON COLUMN transactions.description
    IS 'Optional description of the transaction';
COMMENT ON COLUMN transactions.saga_id
    IS 'Saga correlation ID for distributed transaction tracking';
COMMENT ON COLUMN transactions.saga_step
    IS 'Current step in the saga execution';
COMMENT ON COLUMN transactions.saga_state
    IS 'Current saga state: STARTED, RESERVED, FRAUD_CHECK, BALANCE_UPDATED, COMPLETED, COMPENSATING, ROLLED_BACK, FAILED';
COMMENT ON COLUMN transactions.transaction_date
    IS 'Date and time when the transaction occurred';
COMMENT ON COLUMN transactions.created_at
    IS 'Timestamp when the transaction record was created';
COMMENT ON COLUMN transactions.updated_at
    IS 'Timestamp when the transaction record was last updated';
COMMENT ON COLUMN transactions.created_by
    IS 'User ID who created the transaction record';
COMMENT ON COLUMN transactions.updated_by
    IS 'User ID who last updated the transaction record';
COMMENT ON COLUMN transactions.version
    IS 'Optimistic locking version';

-- 2. Distributed Saga Instances (Minimal state linked to transactions via FK)
CREATE TABLE IF NOT EXISTS sagas
(
    id               UUID                     NOT NULL,
    transaction_id   UUID                     NOT NULL,
    saga_state       VARCHAR(30)              NOT NULL,
    error_message    VARCHAR(1000),
    completed_at     TIMESTAMP WITH TIME ZONE,

    -- Audit fields
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT                   NOT NULL DEFAULT 0,

    CONSTRAINT pk_sagas
        PRIMARY KEY (id),

    CONSTRAINT fk_sagas_transaction
        FOREIGN KEY (transaction_id)
        REFERENCES transactions (id),

    CONSTRAINT ck_sagas_state
        CHECK (saga_state IN (
            'STARTED',
            'RESERVED',
            'FRAUD_CHECK',
            'BALANCE_UPDATED',
            'COMPLETED',
            'COMPENSATING',
            'ROLLED_BACK',
            'FAILED'
        ))
);

CREATE INDEX IF NOT EXISTS idx_sagas_transaction_id
    ON sagas(transaction_id);

CREATE INDEX IF NOT EXISTS idx_sagas_saga_state
    ON sagas(saga_state);

CREATE INDEX IF NOT EXISTS idx_sagas_created_at
    ON sagas(created_at);

COMMENT ON TABLE sagas
    IS 'Tracks saga instances for distributed transaction orchestration - minimal state only';
COMMENT ON COLUMN sagas.id
    IS 'Primary key generated as UUID';
COMMENT ON COLUMN sagas.transaction_id
    IS 'References the transaction this saga belongs to (FK to transactions.id)';
COMMENT ON COLUMN sagas.saga_state
    IS 'Current saga state: STARTED, RESERVED, FRAUD_CHECK, BALANCE_UPDATED, COMPLETED, COMPENSATING, ROLLED_BACK, FAILED';
COMMENT ON COLUMN sagas.error_message
    IS 'Error details when saga fails';
COMMENT ON COLUMN sagas.completed_at
    IS 'Timestamp when saga reached terminal state';

-- 3. Saga Step Executions Audit
CREATE TABLE IF NOT EXISTS saga_step_executions
(
    id               UUID                     NOT NULL,
    saga_id          UUID                     NOT NULL,
    step_name        VARCHAR(50)              NOT NULL,
    step_status      VARCHAR(30)              NOT NULL,
    attempt_count    INT                      NOT NULL DEFAULT 1,
    payload          TEXT,
    error_message    VARCHAR(1000),
    executed_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_saga_step_executions PRIMARY KEY (id),
    CONSTRAINT fk_saga_step_executions_saga FOREIGN KEY (saga_id) REFERENCES sagas (id) ON DELETE CASCADE,
    CONSTRAINT ck_saga_step_status CHECK (step_status IN ('STARTED', 'PENDING', 'SUCCESS', 'FAILED', 'COMPENSATED')),
    CONSTRAINT uq_saga_step_name UNIQUE (saga_id, step_name)
);

CREATE INDEX IF NOT EXISTS idx_saga_step_executions_saga_id
    ON saga_step_executions(saga_id);
