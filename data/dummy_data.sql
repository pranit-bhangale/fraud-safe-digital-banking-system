CREATE EXTENSION IF NOT EXISTS "pgcrypto";
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "postgres_fdw";

CREATE OR REPLACE FUNCTION random_amount(min_val numeric, max_val numeric)
RETURNS numeric AS $$
SELECT round((random() * (max_val - min_val) + min_val)::numeric, 2);
$$ LANGUAGE sql IMMUTABLE;

CREATE OR REPLACE FUNCTION random_timestamp(days_back int)
RETURNS timestamp with time zone AS $$
SELECT (now() - (random() * days_back || ' days')::interval);
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_account_no()
RETURNS varchar AS $$
SELECT 'ACC-' || lpad(floor(random() * 1000000000)::text, 10, '0');
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_reference_no()
RETURNS varchar AS $$
SELECT 'TXN-' || upper(md5(random()::text || clock_timestamp()::text)::text) substring(1, 12);
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_order_reference()
RETURNS varchar AS $$
SELECT 'ORD-' || upper(md5(random()::text || clock_timestamp()::text)::text) substring(1, 12);
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_event_id()
RETURNS varchar AS $$
SELECT 'evt-' || upper(md5(random()::text || clock_timestamp()::text)::text) substring(1, 16);
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION random_array_element(anyarray)
RETURNS anyelement AS $$
SELECT $1[1 + floor(random() * array_length($1, 1))];
$$ LANGUAGE sql IMMUTABLE;

-- FDW SETUP PROCEDURES

-- Run in account_db to access user_db.users
CREATE OR REPLACE PROCEDURE setup_fdw_account_db(
    p_host text DEFAULT 'localhost',
    p_port int DEFAULT 5432,
    p_user_db text DEFAULT 'user_db',
    p_user text DEFAULT 'postgres',
    p_password text DEFAULT 'postgres'
)
LANGUAGE plpgsql AS $$
BEGIN
    -- Create server
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'user_server') THEN
        EXECUTE format('CREATE SERVER user_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)', p_host, p_user_db, p_port);
    END IF;

    -- Create user mapping
    IF NOT EXISTS (SELECT 1 FROM pg_user_mapping WHERE umuser = (SELECT usesysid FROM pg_user WHERE usename = CURRENT_USER) AND srvname = 'user_server') THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER user_server OPTIONS (user %L, password %L)', p_user, p_password);
    END IF;

    -- Create foreign table for users
    IF NOT EXISTS (SELECT 1 FROM pg_class WHERE relname = 'fdw_users') THEN
        EXECUTE $$CREATE FOREIGN TABLE fdw_users (id UUID, username VARCHAR(50), email VARCHAR(255)) SERVER user_server OPTIONS (schema_name 'public', table_name 'users')$$;
    END IF;

    RAISE NOTICE 'FDW setup complete for account_db -> user_db';
END;
$$;

-- Run in transaction_db to access account_db.accounts
CREATE OR REPLACE PROCEDURE setup_fdw_transaction_db(
    p_host text DEFAULT 'localhost',
    p_port int DEFAULT 5432,
    p_account_db text DEFAULT 'account_db',
    p_user text DEFAULT 'postgres',
    p_password text DEFAULT 'postgres'
)
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'account_server') THEN
        EXECUTE format('CREATE SERVER account_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)', p_host, p_account_db, p_port);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_user_mapping WHERE umuser = (SELECT usesysid FROM pg_user WHERE usename = CURRENT_USER) AND srvname = 'account_server') THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER account_server OPTIONS (user %L, password %L)', p_user, p_password);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_class WHERE relname = 'fdw_accounts') THEN
        EXECUTE $$CREATE FOREIGN TABLE fdw_accounts (account_no VARCHAR(20), user_id UUID, account_type VARCHAR(20), account_status VARCHAR(20)) SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts')$$;
    END IF;

    RAISE NOTICE 'FDW setup complete for transaction_db -> account_db';
END;
$$;

-- Run in payment_db to access account_db.accounts and transaction_db.transactions
CREATE OR REPLACE PROCEDURE setup_fdw_payment_db(
    p_host text DEFAULT 'localhost',
    p_port int DEFAULT 5432,
    p_account_db text DEFAULT 'account_db',
    p_transaction_db text DEFAULT 'transaction_db',
    p_user text DEFAULT 'postgres',
    p_password text DEFAULT 'postgres'
)
LANGUAGE plpgsql AS $$
BEGIN
    -- Account server
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'account_server') THEN
        EXECUTE format('CREATE SERVER account_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)', p_host, p_account_db, p_port);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_user_mapping WHERE umuser = (SELECT usesysid FROM pg_user WHERE usename = CURRENT_USER) AND srvname = 'account_server') THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER account_server OPTIONS (user %L, password %L)', p_user, p_password);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_class WHERE relname = 'fdw_accounts') THEN
        EXECUTE $$CREATE FOREIGN TABLE fdw_accounts (account_no VARCHAR(20)) SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts')$$;
    END IF;

    -- Transaction server
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'transaction_server') THEN
        EXECUTE format('CREATE SERVER transaction_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)', p_host, p_transaction_db, p_port);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_user_mapping WHERE umuser = (SELECT usesysid FROM pg_user WHERE usename = CURRENT_USER) AND srvname = 'transaction_server') THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER transaction_server OPTIONS (user %L, password %L)', p_user, p_password);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_class WHERE relname = 'fdw_transactions') THEN
        EXECUTE $$CREATE FOREIGN TABLE fdw_transactions (id UUID, account_no VARCHAR(20), status VARCHAR(30)) SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions')$$;
    END IF;

    RAISE NOTICE 'FDW setup complete for payment_db -> account_db, transaction_db';
END;
$$;

-- USER_DB PROCEDURES
CREATE OR REPLACE PROCEDURE generate_all_users()
LANGUAGE plpgsql AS $$
DECLARE
    i int;
    v_username varchar;
    v_email varchar;
    v_first_name varchar;
    v_last_name varchar;
    v_password varchar;
    first_names varchar[] := ARRAY['John','Jane','Michael','Emily','David','Sarah','Robert','Lisa','William','Jennifer',
           'James','Amanda','Christopher','Melissa','Daniel','Michelle','Matthew','Kimberly',
           'Anthony','Donna','Mark','Carol','Steven','Dorothy','Paul','Ruth','Andrew','Sharon',
           'Joshua','Laura','Kenneth','Cynthia','Kevin','Kathleen','Brian','Amy','George','Angela',
           'Edward','Brenda','Ronald','Emma','Timothy','Olivia','Jason','Sophia','Jeffrey','Ava',
           'Ryan','Isabella','Jacob','Mia','Gary','Charlotte','Nicholas','Amelia','Eric','Harper',
           'Stephen','Evelyn','Jonathan','Abigail','Larry','Emily','Justin','Elizabeth','Scott','Mila',
           'Brandon','Ella','Benjamin','Avery','Samuel','Sofia','Gregory','Camila','Alexander','Aria'];
    last_names varchar[] := ARRAY['Smith','Johnson','Williams','Brown','Jones','Garcia','Miller','Davis','Rodriguez','Martinez',
           'Hernandez','Lopez','Gonzalez','Wilson','Anderson','Thomas','Taylor','Moore','Jackson','Martin',
           'Lee','Perez','Thompson','White','Harris','Sanchez','Clark','Ramirez','Lewis','Robinson',
           'Walker','Young','Allen','King','Wright','Scott','Torres','Nguyen','Hill','Flores',
           'Green','Adams','Nelson','Baker','Hall','Rivera','Campbell','Mitchell','Carter','Roberts'];
BEGIN
    INSERT INTO roles (id, name, description) VALUES
        (1, 'ADMIN', 'System Administrator with full management and audit privileges'),
        (2, 'MANAGER', 'Bank Branch Manager with operational review and override authority'),
        (3, 'CUSTOMER', 'Standard Banking Customer with personal account and transfer access')
    ON CONFLICT (id) DO NOTHING;

    FOR i IN 1..1000 LOOP
        v_username := 'user_' || lpad(i::text, 4, '0');
        v_email := v_username || '@example.com';
        v_first_name := random_array_element(first_names);
        v_last_name := random_array_element(last_names);
        v_password := crypt('Password123!', gen_salt('bf'));
        
        INSERT INTO users (id, username, password, email, first_name, last_name, version)
        VALUES (gen_random_uuid(), v_username, v_password, v_email, v_first_name, v_last_name, 0)
        ON CONFLICT (username) DO NOTHING;
        
        INSERT INTO user_roles (user_id, role_id)
        SELECT id, 3 FROM users WHERE username = v_username
        ON CONFLICT DO NOTHING;
    END LOOP;
    
    RAISE NOTICE 'User generation complete. Total: %', (SELECT count(*) FROM users);
END;
$$;

-- ACCOUNT_DB PROCEDURES
CREATE OR REPLACE PROCEDURE setup_account_types()
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO account_types (type_code, name, min_opening_balance, daily_transfer_limit, is_active) VALUES
        ('SAVING', 'Savings Account', 100.00, 25000.00, TRUE),
        ('CURRENT', 'Current Checking Account', 500.00, 100000.00, TRUE),
        ('BUSINESS', 'Business Corporate Account', 1000.00, 500000.00, TRUE),
        ('SALARY', 'Salary Account', 0.00, 50000.00, TRUE),
        ('FIXED_DEPOSIT', 'Fixed Term Deposit Account', 1000.00, 0.00, TRUE)
    ON CONFLICT (type_code) DO NOTHING;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_accounts_for_user(p_user_id uuid, p_account_count int DEFAULT 2)
LANGUAGE plpgsql AS $$
DECLARE
    v_account_no varchar;
    v_account_type varchar;
    v_account_status varchar;
    v_balance numeric;
    v_reserved_balance numeric;
    v_created_at timestamptz;
    i int;
    account_types varchar[] := ARRAY['SAVING','CURRENT','SALARY','BUSINESS','FIXED_DEPOSIT'];
    account_statuses varchar[] := ARRAY['ACTIVE','ACTIVE','ACTIVE','ACTIVE','INACTIVE','FROZEN'];
BEGIN
    FOR i IN 1..p_account_count LOOP
        v_account_no := generate_account_no();
        v_account_type := random_array_element(account_types);
        v_account_status := random_array_element(account_statuses);
        v_balance := round((random() * 50000 + 100)::numeric, 2);
        v_reserved_balance := round((random() * 5000)::numeric, 2);
        v_created_at := now() - (random() * 730 || ' days')::interval;
        
        IF v_balance < v_reserved_balance THEN
            v_balance := v_reserved_balance + 100;
        END IF;
        
        INSERT INTO accounts (id, account_no, user_id, account_type, account_status, 
                              balance, reserved_balance, created_at, updated_at, created_by, updated_by, version)
        VALUES (gen_random_uuid(), v_account_no, p_user_id, v_account_type, v_account_status,
                v_balance, v_reserved_balance, v_created_at, now(), p_user_id, p_user_id, 0)
        ON CONFLICT (account_no) DO NOTHING;
    END LOOP;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_all_accounts()
LANGUAGE plpgsql AS $$
DECLARE
    v_user_id uuid;
    v_account_count int;
BEGIN
    CALL setup_account_types();
    
    -- Query ACTUAL users table in user_db via FDW
    FOR v_user_id IN SELECT id FROM fdw_users LOOP
        v_account_count := 1 + floor(random() * 3);
        CALL generate_accounts_for_user(v_user_id, v_account_count);
    END LOOP;
    
    RAISE NOTICE 'Account generation complete. Total: %', (SELECT count(*) FROM accounts);
END;
$$;

-- TRANSACTION_DB PROCEDURES
CREATE OR REPLACE PROCEDURE generate_transaction_for_account(
    p_account_no varchar,
    p_user_id uuid,
    p_account_type varchar,
    p_pattern varchar,
    p_amount numeric,
    p_txn_date timestamptz,
    p_fraud_score int DEFAULT 0,
    p_rejection_reason varchar DEFAULT NULL
)
LANGUAGE plpgsql AS $$
DECLARE
    v_transaction_type varchar;
    v_receiver_account_no varchar;
    v_description varchar;
    v_status varchar;
    v_saga_id uuid;
    v_balance_after numeric;
    v_current_balance numeric;
BEGIN
    CASE p_pattern
        WHEN 'SALARY_DEPOSIT' THEN v_transaction_type := 'CREDIT'; v_status := 'COMPLETED'; v_description := 'Monthly salary deposit from employer';
        WHEN 'EXPENSE' THEN v_transaction_type := 'DEBIT'; v_status := 'COMPLETED'; v_description := (ARRAY['Grocery shopping','Utility bill payment','Rent payment','Restaurant dining','Online shopping','Fuel purchase','Pharmacy','Entertainment','Clothing','Home supplies'])[1 + floor(random() * 10)];
        WHEN 'SAVINGS' THEN v_transaction_type := 'CREDIT'; v_status := 'COMPLETED'; v_description := 'Monthly savings deposit';
        WHEN 'TRANSFER' THEN v_transaction_type := 'TRANSFER'; v_status := 'COMPLETED'; v_description := 'Transfer to another account';
            SELECT account_no INTO v_receiver_account_no FROM fdw_accounts WHERE user_id != p_user_id AND account_status = 'ACTIVE' ORDER BY random() LIMIT 1;
        WHEN 'FRAUD_HIGH_VALUE' THEN v_transaction_type := 'TRANSFER'; v_status := 'REJECTED_FRAUD'; v_description := 'Suspicious transfer to external account';
            SELECT account_no INTO v_receiver_account_no FROM fdw_accounts WHERE user_id != p_user_id AND account_status = 'ACTIVE' ORDER BY random() LIMIT 1;
        WHEN 'FRAUD_VELOCITY' THEN v_transaction_type := 'TRANSFER'; v_status := 'REJECTED_FRAUD'; v_description := 'Suspicious transfer to external account';
            SELECT account_no INTO v_receiver_account_no FROM fdw_accounts WHERE user_id != p_user_id AND account_status = 'ACTIVE' ORDER BY random() LIMIT 1;
        WHEN 'FRAUD_UNUSUAL_HOURS' THEN v_transaction_type := 'TRANSFER'; v_status := 'REJECTED_FRAUD'; v_description := 'Suspicious transfer to external account';
            SELECT account_no INTO v_receiver_account_no FROM fdw_accounts WHERE user_id != p_user_id AND account_status = 'ACTIVE' ORDER BY random() LIMIT 1;
        WHEN 'FRAUD_ACCOUNT_TAKEOVER' THEN v_transaction_type := 'TRANSFER'; v_status := 'REJECTED_FRAUD'; v_description := 'Suspicious transfer to external account';
            SELECT account_no INTO v_receiver_account_no FROM fdw_accounts WHERE user_id != p_user_id AND account_status = 'ACTIVE' ORDER BY random() LIMIT 1;
        ELSE v_transaction_type := 'DEBIT'; v_status := 'COMPLETED'; v_description := 'Transaction';
    END CASE;
    
    v_saga_id := gen_random_uuid();
    
    IF v_status = 'COMPLETED' THEN
        SELECT balance INTO v_current_balance FROM fdw_accounts WHERE account_no = p_account_no;
        IF v_transaction_type IN ('DEBIT', 'WITHDRAWAL', 'TRANSFER') THEN v_balance_after := v_current_balance - p_amount;
        ELSE v_balance_after := v_current_balance + p_amount; END IF;
    ELSE v_balance_after := NULL; END IF;
    
    INSERT INTO transactions (id, user_id, reference_no, account_no, receiver_account_no, 
                              transaction_type, status, account_type, amount, balance_after,
                              fraud_score, rejection_reasons, description, transaction_date,
                              saga_id, saga_step, saga_state, created_at, updated_at, created_by, updated_by, version)
    VALUES (gen_random_uuid(), p_user_id, generate_reference_no(), p_account_no, v_receiver_account_no,
            v_transaction_type, v_status, p_account_type, p_amount, v_balance_after,
            p_fraud_score, p_rejection_reason, v_description, p_txn_date,
            v_saga_id, 0,
            CASE WHEN v_status = 'COMPLETED' THEN 'COMPLETED'
                 WHEN v_status = 'REJECTED_FRAUD' THEN 'FRAUD_CHECK'
                 ELSE 'FAILED' END,
            p_txn_date, p_txn_date, p_user_id, p_user_id, 0)
    ON CONFLICT (reference_no) DO NOTHING;
    
    INSERT INTO sagas (id, transaction_id, saga_state, error_message, completed_at, created_at, updated_at, created_by, updated_by, version)
    SELECT t.id, v_saga_id,
           CASE WHEN v_status = 'COMPLETED' THEN 'COMPLETED'::varchar
                WHEN v_status = 'REJECTED_FRAUD' THEN 'FRAUD_CHECK'::varchar
                ELSE 'FAILED'::varchar END,
           CASE WHEN v_status = 'REJECTED_FRAUD' THEN p_rejection_reason
                WHEN v_status = 'FAILED' THEN 'Transaction failed during processing'
                ELSE NULL END,
           CASE WHEN v_status IN ('COMPLETED', 'REJECTED_FRAUD', 'FAILED') THEN p_txn_date + interval '1 minute' ELSE NULL END,
           p_txn_date, p_txn_date, p_user_id, p_user_id, 0
    FROM transactions t WHERE t.saga_id = v_saga_id
    ON CONFLICT (id) DO NOTHING;
    
    INSERT INTO saga_step_executions (id, saga_id, step_name, step_status, attempt_count, payload, error_message, executed_at)
    SELECT gen_random_uuid(), v_saga_id, step_name,
           CASE WHEN v_status = 'COMPLETED' THEN 'SUCCESS'
                WHEN v_status = 'REJECTED_FRAUD' AND step_name = 'FRAUD_CHECK' THEN 'FAILED'
                WHEN v_status = 'FAILED' THEN 'FAILED'
                ELSE 'SUCCESS' END,
           1,
           jsonb_build_object('transaction_id', v_saga_id, 'amount', p_amount, 'account_no', p_account_no)::text,
           CASE WHEN v_status = 'REJECTED_FRAUD' AND step_name = 'FRAUD_CHECK' THEN p_rejection_reason
                WHEN v_status = 'FAILED' THEN 'Processing error'
                ELSE NULL END,
           p_txn_date + (step_order || ' seconds')::interval
    FROM (VALUES (1, 'RESERVE_BALANCE'), (2, 'FRAUD_CHECK'), (3, 'UPDATE_BALANCE'), (4, 'COMPLETE')) AS steps(step_order, step_name)
    WHERE v_status IN ('COMPLETED', 'REJECTED_FRAUD', 'FAILED')
    ON CONFLICT (saga_id, step_name) DO NOTHING;
    
    INSERT INTO processed_transactions (id, transaction_id, saga_id, account_no, operation_type, amount, result_status, result_message, created_at, updated_at, created_by, updated_by, version)
    SELECT gen_random_uuid(), t.id, v_saga_id, p_account_no,
           CASE WHEN v_transaction_type IN ('DEBIT', 'WITHDRAWAL', 'TRANSFER') THEN 'DEBIT'
                WHEN v_transaction_type IN ('CREDIT', 'DEPOSIT') THEN 'CREDIT'
                ELSE 'RESERVE' END,
           p_amount,
           CASE WHEN v_status = 'COMPLETED' THEN 'SUCCESS' ELSE 'FAILURE' END,
           CASE WHEN v_status = 'REJECTED_FRAUD' THEN p_rejection_reason
                WHEN v_status = 'FAILED' THEN 'Transaction processing failed'
                ELSE NULL END,
           p_txn_date, p_txn_date, p_user_id, p_user_id, 0
    FROM transactions t WHERE t.saga_id = v_saga_id
    ON CONFLICT (transaction_id, saga_id, operation_type) DO NOTHING;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_transactions_for_account(p_account_no varchar, p_user_id uuid, p_account_type varchar)
LANGUAGE plpgsql AS $$
DECLARE v_amount numeric; v_txn_date timestamptz; i int;
BEGIN
    IF p_account_type = 'SALARY' THEN
        FOR i IN 1..24 LOOP v_amount := round((random() * 3000 + 3000)::numeric, 2); v_txn_date := now() - (24 - i) * interval '1 month' - (random() * 5 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'SALARY_DEPOSIT', v_amount, v_txn_date); END LOOP;
    END IF;
    IF p_account_type IN ('SAVING', 'CURRENT', 'SALARY') THEN
        FOR i IN 1..104 LOOP v_amount := round((random() * 200 + 20)::numeric, 2); v_txn_date := now() - (104 - i) * interval '1 week' - (random() * 6 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'EXPENSE', v_amount, v_txn_date); END LOOP;
    END IF;
    IF p_account_type = 'SAVING' THEN
        FOR i IN 1..24 LOOP v_amount := round((random() * 500 + 100)::numeric, 2); v_txn_date := now() - (24 - i) * interval '1 month' - (random() * 10 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'SAVINGS', v_amount, v_txn_date); END LOOP;
    END IF;
    IF p_account_type IN ('CURRENT', 'SAVING', 'BUSINESS') THEN
        FOR i IN 1..8 LOOP v_amount := round((random() * 2000 + 500)::numeric, 2); v_txn_date := now() - (8 - i) * interval '3 months' - (random() * 30 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'TRANSFER', v_amount, v_txn_date); END LOOP;
    END IF;
    IF random() < 0.02 THEN v_amount := round((random() * 50000 + 10000)::numeric, 2); v_txn_date := now() - (random() * 30 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_HIGH_VALUE', v_amount, v_txn_date, 85 + floor(random() * 15), 'High-value transfer to newly created account; unusual geographic location; velocity anomaly'); END IF;
    IF random() < 0.015 THEN v_amount := round((random() * 5000 + 1000)::numeric, 2); v_txn_date := now() - (random() * 7 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_VELOCITY', v_amount, v_txn_date, 70 + floor(random() * 20), 'Rapid successive transactions; multiple accounts targeted; automated pattern detected'); END IF;
    IF random() < 0.01 THEN v_amount := round((random() * 10000 + 2000)::numeric, 2); v_txn_date := now() - (random() * 14 || ' days')::interval + (2 + random() * 4) * interval '1 hour'; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_UNUSUAL_HOURS', v_amount, v_txn_date, 60 + floor(random() * 25), 'Transaction at unusual hours (2-6 AM); new device; location mismatch'); END IF;
    IF random() < 0.005 THEN v_amount := round((random() * 25000 + 5000)::numeric, 2); v_txn_date := now() - (random() * 21 || ' days')::interval; CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_ACCOUNT_TAKEOVER', v_amount, v_txn_date, 90 + floor(random() * 10), 'Suspected account takeover; password reset followed by large transfer; new beneficiary added'); END IF;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_all_transactions()
LANGUAGE plpgsql AS $$
DECLARE v_account record; v_count int := 0;
BEGIN
    -- Query ACTUAL accounts table in account_db via FDW
    FOR v_account IN SELECT account_no, user_id, account_type FROM fdw_accounts WHERE account_status = 'ACTIVE' LOOP
        CALL generate_transactions_for_account(v_account.account_no, v_account.user_id, v_account.account_type);
        v_count := v_count + 1;
        IF v_count % 50 = 0 THEN RAISE NOTICE 'Processed % accounts', v_count; END IF;
    END LOOP;
    RAISE NOTICE 'Transaction generation complete. Total: %', (SELECT count(*) FROM transactions);
END;
$$;

-- PAYMENT_DB PROCEDURES
CREATE OR REPLACE PROCEDURE generate_payment_orders()
LANGUAGE plpgsql AS $$
DECLARE v_account_no varchar; v_transaction_id uuid; v_amount numeric; v_status varchar; v_failure_reason varchar; v_idempotency_key varchar; v_created_at timestamptz;
BEGIN
    FOR v_account_no IN SELECT account_no FROM fdw_accounts WHERE account_status = 'ACTIVE' LOOP
        IF random() < 0.3 THEN
            v_amount := round((random() * 500 + 10)::numeric, 2);
            v_status := (ARRAY['CREATED','FRAUD_CHECK','PROCESSING','COMPLETED','DECLINED_FRAUD','FAILED'])[1 + floor(random() * 6)];
            v_failure_reason := CASE WHEN random() < 0.1 THEN 'Fraud check failed' ELSE NULL END;
            v_idempotency_key := 'idem-' || upper(md5(random()::text || clock_timestamp()::text)::text) substring(1, 32);
            v_created_at := now() - (random() * 180 || ' days')::interval;
            v_transaction_id := CASE WHEN random() < 0.7 THEN (SELECT id FROM fdw_transactions WHERE account_no = v_account_no AND status = 'COMPLETED' ORDER BY random() LIMIT 1) ELSE NULL END;
            INSERT INTO payment_orders (id, order_reference, merchant_id, customer_account_no, amount, currency, status, transaction_id, failure_reason, idempotency_key, created_at, updated_at)
            VALUES (gen_random_uuid(), generate_order_reference(), gen_random_uuid(), v_account_no, v_amount, 'USD', v_status, v_transaction_id, v_failure_reason, v_idempotency_key, v_created_at, now())
            ON CONFLICT (order_reference) DO NOTHING;
        END IF;
    END LOOP;
    
    INSERT INTO webhook_subscriptions (id, merchant_id, target_url, secret_key, event_types, is_active, created_at)
    SELECT gen_random_uuid(), gen_random_uuid(), 'https://merchant' || gs || '.example.com/webhooks/payment', 'whsec_' || upper(md5(random()::text || clock_timestamp()::text)::text) substring(1, 32), 'payment.completed,payment.failed,payment.refunded', true, now() - (random() * 365 || ' days')::interval
    FROM generate_series(1, 50) as gs ON CONFLICT DO NOTHING;
    
    INSERT INTO webhook_deliveries (id, subscription_id, event_id, event_type, payload, signature_header, http_status_code, response_body, attempt_count, delivery_status, next_retry_at, delivered_at, created_at)
    SELECT gen_random_uuid(), ws.id, generate_event_id(), (ARRAY['payment.completed','payment.failed','payment.refunded'])[1 + floor(random() * 3)], jsonb_build_object('order_id', 'ORD-' || upper(md5(random()::text)::text) substring(1, 12), 'amount', round((random() * 1000)::numeric, 2), 'status', 'completed')::text, 'sha256=' || upper(md5(random()::text)::text) substring(1, 64), CASE WHEN random() < 0.85 THEN 200 ELSE (ARRAY[400, 401, 404, 500, 502, 503])[1 + floor(random() * 6)] END, CASE WHEN random() < 0.85 THEN 'OK' ELSE '{"error": "Internal server error"}' END, floor(random() * 3) + 1, (ARRAY['PENDING','DELIVERED','RETRYING','FAILED'])[1 + floor(random() * 4)], CASE WHEN random() < 0.2 THEN now() + interval '5 minutes' ELSE NULL END, CASE WHEN random() < 0.8 THEN now() - (random() * 30 || ' days')::interval ELSE NULL END, now() - (random() * 30 || ' days')::interval
    FROM webhook_subscriptions ws CROSS JOIN LATERAL generate_series(1, 10 + floor(random() * 20)) ON CONFLICT DO NOTHING;
    
    RAISE NOTICE 'Payment data generation complete';
END;
$$;

-- NOTIFICATION_DB PROCEDURES
CREATE OR REPLACE PROCEDURE generate_notification_audits(p_count int DEFAULT 5000)
LANGUAGE plpgsql AS $$
DECLARE i int;
BEGIN
    FOR i IN 1..p_count LOOP
        INSERT INTO notification_audits (id, event_id, source, destination, status, notification_type, channel, error_message, attempts, created_at, updated_at, version)
        VALUES (gen_random_uuid(), generate_event_id(), (ARRAY['transaction-service','account-service','fraud-detection','payment-service','user-service'])[1 + floor(random() * 5)], (ARRAY['user@example.com','+15551234567','internal','push_token_abc123'])[1 + floor(random() * 4)], (ARRAY['QUEUED','PROCESSING','SENT','DELIVERED','FAILED'])[1 + floor(random() * 5)], (ARRAY['FRAUD_ALERT','OTP','WELCOME','TXN_SUCCESS','TXN_FAILED'])[1 + floor(random() * 5)], (ARRAY['SMS','EMAIL','INTERNAL','PUSH'])[1 + floor(random() * 4)], CASE WHEN random() < 0.1 THEN 'Delivery failed: invalid destination' ELSE NULL END, floor(random() * 3) + 1, now() - (random() * 365 || ' days')::interval, now(), 0) ON CONFLICT DO NOTHING;
    END LOOP;
    RAISE NOTICE 'Notification audits generated: %', (SELECT count(*) FROM notification_audits);
END;
$$;

-- VERIFICATION
CREATE OR REPLACE FUNCTION get_data_summary()
RETURNS TABLE(table_name varchar, record_count bigint) AS $$
BEGIN
    RETURN QUERY
    SELECT 'users', count(*) FROM users UNION ALL SELECT 'user_roles', count(*) FROM user_roles UNION ALL SELECT 'roles', count(*) FROM roles UNION ALL SELECT 'accounts', count(*) FROM accounts UNION ALL SELECT 'account_types', count(*) FROM account_types UNION ALL SELECT 'transactions', count(*) FROM transactions UNION ALL SELECT 'sagas', count(*) FROM sagas UNION ALL SELECT 'saga_step_executions', count(*) FROM saga_step_executions UNION ALL SELECT 'processed_transactions', count(*) FROM processed_transactions UNION ALL SELECT 'payment_orders', count(*) FROM payment_orders UNION ALL SELECT 'webhook_subscriptions', count(*) FROM webhook_subscriptions UNION ALL SELECT 'webhook_deliveries', count(*) FROM webhook_deliveries UNION ALL SELECT 'notification_audits', count(*) FROM notification_audits;
END;
$$ LANGUAGE plpgsql;

-- END