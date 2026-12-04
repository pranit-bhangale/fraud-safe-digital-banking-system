-- Account Service Consolidated Initial Schema (V1)

-- 1. Account Types (Reference table in strict BCNF)
CREATE TABLE IF NOT EXISTS account_types
(
    type_code            VARCHAR(20)    NOT NULL,
    name                 VARCHAR(50)    NOT NULL,
    min_opening_balance  NUMERIC(19, 2) NOT NULL DEFAULT 0.00,
    daily_transfer_limit NUMERIC(19, 2) NOT NULL DEFAULT 50000.00,
    is_active            BOOLEAN        NOT NULL DEFAULT TRUE,

    CONSTRAINT pk_account_types PRIMARY KEY (type_code),
    CONSTRAINT ck_account_types_min_balance CHECK (min_opening_balance >= 0),
    CONSTRAINT ck_account_types_daily_limit CHECK (daily_transfer_limit >= 0)
);

INSERT INTO account_types (type_code, name, min_opening_balance, daily_transfer_limit, is_active)
VALUES
    ('SAVING', 'Savings Account', 100.00, 25000.00, TRUE),
    ('CURRENT', 'Current Checking Account', 500.00, 100000.00, TRUE),
    ('BUSINESS', 'Business Corporate Account', 1000.00, 500000.00, TRUE),
    ('SALARY', 'Salary Account', 0.00, 50000.00, TRUE),
    ('FIXED_DEPOSIT', 'Fixed Term Deposit Account', 1000.00, 0.00, TRUE)
ON CONFLICT (type_code) DO NOTHING;

-- 2. Customer Bank Accounts
CREATE TABLE IF NOT EXISTS accounts
(
    id               UUID                     NOT NULL,
    account_no       BIGINT                   NOT NULL,
    user_id          UUID                     NOT NULL,
    account_type     VARCHAR(20)              NOT NULL,
    account_status   VARCHAR(20)              NOT NULL,
    balance          NUMERIC(19, 2)           NOT NULL DEFAULT 0.00,
    reserved_balance NUMERIC(19, 2)           NOT NULL DEFAULT 0.00,

    -- Audit fields
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT                   NOT NULL DEFAULT 0,

    CONSTRAINT pk_accounts
        PRIMARY KEY (id),

    CONSTRAINT uq_accounts_account_no
        UNIQUE (account_no),

    CONSTRAINT fk_accounts_account_type
        FOREIGN KEY (account_type) REFERENCES account_types (type_code),

    CONSTRAINT ck_accounts_account_no_14_digits
        CHECK (account_no BETWEEN 10000000000000 AND 99999999999999),

    CONSTRAINT ck_accounts_account_type
        CHECK (account_type IN (
            'SAVING',
            'CURRENT',
            'BUSINESS',
            'SALARY',
            'FIXED_DEPOSIT'
        )),

    CONSTRAINT ck_accounts_account_status
        CHECK (account_status IN (
            'PENDING',
            'ACTIVE',
            'INACTIVE',
            'FROZEN',
            'BLOCKED',
            'CLOSED'
        )),

    CONSTRAINT ck_accounts_balance_non_negative
        CHECK (balance >= 0),

    CONSTRAINT ck_accounts_reserved_balance_non_negative
        CHECK (reserved_balance >= 0),

    CONSTRAINT ck_accounts_available_balance_non_negative
        CHECK (balance - reserved_balance >= 0),

    CONSTRAINT ck_accounts_version_non_negative
        CHECK (version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_accounts_user_id
    ON accounts(user_id);

CREATE INDEX IF NOT EXISTS idx_accounts_account_status
    ON accounts(account_status);

CREATE INDEX IF NOT EXISTS idx_accounts_account_type
    ON accounts(account_type);

CREATE INDEX IF NOT EXISTS idx_accounts_created_at
    ON accounts(created_at);

CREATE INDEX IF NOT EXISTS idx_accounts_created_by
    ON accounts(created_by);

COMMENT ON TABLE accounts
    IS 'Stores customer bank account information';
COMMENT ON COLUMN accounts.id
    IS 'Primary key generated as UUID';
COMMENT ON COLUMN accounts.account_no
    IS 'Unique bank account number';
COMMENT ON COLUMN accounts.user_id
    IS 'References the owner user ID';
COMMENT ON COLUMN accounts.account_type
    IS 'Type of bank account';
COMMENT ON COLUMN accounts.account_status
    IS 'Current lifecycle status of the bank account';
COMMENT ON COLUMN accounts.balance
    IS 'Current account balance with precision of 19 digits and 2 decimal places';
COMMENT ON COLUMN accounts.reserved_balance
    IS 'Amount reserved for pending transactions (saga pattern)';
COMMENT ON COLUMN accounts.created_at
    IS 'Timestamp when the account was created';
COMMENT ON COLUMN accounts.updated_at
    IS 'Timestamp when the account was last updated';
COMMENT ON COLUMN accounts.created_by
    IS 'User ID who created the account';
COMMENT ON COLUMN accounts.updated_by
    IS 'User ID who last updated the account';
COMMENT ON COLUMN accounts.version
    IS 'Optimistic locking version';

-- 3. Idempotency tracking for balance operations
CREATE TABLE IF NOT EXISTS processed_transactions
(
    id               UUID                     NOT NULL,
    transaction_id   UUID                     NOT NULL,
    saga_id          UUID                     NOT NULL,
    user_id          UUID                     NOT NULL,
    account_no       BIGINT                   NOT NULL,
    operation_type   VARCHAR(20)              NOT NULL,
    amount           NUMERIC(19, 2),
    result_status    VARCHAR(20)              NOT NULL,
    result_message   VARCHAR(500),

    -- Audit fields
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT                   NOT NULL DEFAULT 0,

    CONSTRAINT pk_processed_transactions
        PRIMARY KEY (id),

    CONSTRAINT uq_processed_transactions_idempotency
        UNIQUE (transaction_id, saga_id, operation_type),

    CONSTRAINT ck_processed_transactions_operation_type
        CHECK (operation_type IN ('RESERVE', 'RELEASE', 'DEBIT', 'CREDIT')),

    CONSTRAINT ck_processed_transactions_result_status
        CHECK (result_status IN ('SUCCESS', 'FAILURE'))
);

CREATE INDEX IF NOT EXISTS idx_processed_transactions_txn_saga
    ON processed_transactions(transaction_id, saga_id);

CREATE INDEX IF NOT EXISTS idx_processed_transactions_user_id
    ON processed_transactions(user_id);

COMMENT ON TABLE processed_transactions
    IS 'Idempotency tracking for balance operations - prevents duplicate processing';
COMMENT ON COLUMN processed_transactions.id
    IS 'Primary key generated as UUID';
COMMENT ON COLUMN processed_transactions.transaction_id
    IS 'Transaction ID from transaction service';
COMMENT ON COLUMN processed_transactions.saga_id
    IS 'Saga ID from transaction service';
COMMENT ON COLUMN processed_transactions.user_id
    IS 'User ID from JWT SecurityContext (or account owner fallback for async Saga steps)';
COMMENT ON COLUMN processed_transactions.account_no
    IS 'Account number the operation was performed on';
COMMENT ON COLUMN processed_transactions.operation_type
    IS 'Type of balance operation: RESERVE, RELEASE, DEBIT, CREDIT';
COMMENT ON COLUMN processed_transactions.result_status
    IS 'Result of the operation: SUCCESS or FAILURE';
COMMENT ON COLUMN processed_transactions.result_message
    IS 'Error message if operation failed';
