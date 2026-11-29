-- Migration to add OPENING transaction type constraint for initial account funding
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS ck_transactions_type;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_type
    CHECK (transaction_type IN (
        'CREDIT',
        'DEBIT',
        'WITHDRAWAL',
        'DEPOSIT',
        'TRANSFER',
        'OPENING'
    ));
