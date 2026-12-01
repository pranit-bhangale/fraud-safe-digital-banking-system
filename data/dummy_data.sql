CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS postgres_fdw;

-- ============================================================
-- HELPERS (all VOLATILE because they use random())
-- ============================================================
CREATE OR REPLACE FUNCTION random_amount(min_val numeric, max_val numeric)
RETURNS numeric AS $$
    SELECT round((random() * (max_val - min_val) + min_val)::numeric, 2);
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION random_timestamp(days_back int)
RETURNS timestamptz AS $$
    SELECT now() - (random() * days_back) * interval '1 day';
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_account_no()
RETURNS varchar AS $$
    SELECT 'ACC-' || lpad(floor(random() * 1000000000)::bigint::text, 10, '0');
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_reference_no()
RETURNS varchar AS $$
    SELECT 'TXN-' || upper(left(md5(random()::text || clock_timestamp()::text), 12));
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_order_reference()
RETURNS varchar AS $$
    SELECT 'ORD-' || upper(left(md5(random()::text || clock_timestamp()::text), 12));
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_event_id()
RETURNS varchar AS $$
    SELECT 'evt-' || upper(left(md5(random()::text || clock_timestamp()::text), 16));
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION random_array_element(anyarray)
RETURNS anyelement AS $$
    SELECT $1[1 + floor(random() * array_length($1, 1))::int];
$$ LANGUAGE sql VOLATILE;

-- ============================================================
-- FDW SETUP
-- ============================================================
CREATE OR REPLACE PROCEDURE setup_fdw_account_db(
    p_host text DEFAULT 'localhost', p_port int DEFAULT 5432,
    p_user_db text DEFAULT 'user_db',
    p_user text DEFAULT 'postgres', p_password text DEFAULT 'postgres')
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'user_server') THEN
        EXECUTE format('CREATE SERVER user_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_user_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'user_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER user_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    IF to_regclass('public.fdw_users') IS NULL THEN
        CREATE FOREIGN TABLE fdw_users (id uuid, username varchar(50), email varchar(255))
            SERVER user_server OPTIONS (schema_name 'public', table_name 'users');
    END IF;
    RAISE NOTICE 'FDW ready: account_db -> user_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_transaction_db(
    p_host text DEFAULT 'localhost', p_port int DEFAULT 5432,
    p_account_db text DEFAULT 'account_db',
    p_user text DEFAULT 'postgres', p_password text DEFAULT 'postgres')
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'account_server') THEN
        EXECUTE format('CREATE SERVER account_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_account_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'account_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER account_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    IF to_regclass('public.fdw_accounts') IS NULL THEN
        CREATE FOREIGN TABLE fdw_accounts (
            account_no varchar(20), user_id uuid, account_type varchar(20),
            account_status varchar(20), balance numeric(19,2))
            SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');
    END IF;
    RAISE NOTICE 'FDW ready: transaction_db -> account_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_payment_db(
    p_host text DEFAULT 'localhost', p_port int DEFAULT 5432,
    p_account_db text DEFAULT 'account_db', p_transaction_db text DEFAULT 'transaction_db',
    p_user text DEFAULT 'postgres', p_password text DEFAULT 'postgres')
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'account_server') THEN
        EXECUTE format('CREATE SERVER account_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_account_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'account_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER account_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    IF to_regclass('public.fdw_accounts') IS NULL THEN
        CREATE FOREIGN TABLE fdw_accounts (account_no varchar(20), account_status varchar(20))
            SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'transaction_server') THEN
        EXECUTE format('CREATE SERVER transaction_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_transaction_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'transaction_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER transaction_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    IF to_regclass('public.fdw_transactions') IS NULL THEN
        CREATE FOREIGN TABLE fdw_transactions (id uuid, account_no varchar(20), status varchar(30))
            SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions');
    END IF;
    RAISE NOTICE 'FDW ready: payment_db -> account_db, transaction_db';
END;
$$;

-- ============================================================
-- USER_DB
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_all_users()
LANGUAGE plpgsql AS $$
DECLARE
    v_hash varchar := crypt('Password123!', gen_salt('bf'));  -- hash ONCE, not 1000x
    first_names varchar[] := ARRAY['John','Jane','Michael','Emily','David','Sarah','Robert','Lisa','William','Jennifer',
        'James','Amanda','Christopher','Melissa','Daniel','Michelle','Matthew','Kimberly','Anthony','Donna',
        'Mark','Carol','Steven','Dorothy','Paul','Ruth','Andrew','Sharon','Joshua','Laura','Kenneth','Cynthia',
        'Kevin','Kathleen','Brian','Amy','George','Angela','Edward','Brenda','Ronald','Emma','Timothy','Olivia',
        'Jason','Sophia','Jeffrey','Ava','Ryan','Isabella','Jacob','Mia','Gary','Charlotte','Nicholas','Amelia',
        'Eric','Harper','Stephen','Evelyn','Jonathan','Abigail','Larry','Elizabeth','Justin','Scott','Mila',
        'Brandon','Ella','Benjamin','Avery','Samuel','Sofia','Gregory','Camila','Alexander','Aria'];
    last_names varchar[] := ARRAY['Smith','Johnson','Williams','Brown','Jones','Garcia','Miller','Davis','Rodriguez','Martinez',
        'Hernandez','Lopez','Gonzalez','Wilson','Anderson','Thomas','Taylor','Moore','Jackson','Martin',
        'Lee','Perez','Thompson','White','Harris','Sanchez','Clark','Ramirez','Lewis','Robinson',
        'Walker','Young','Allen','King','Wright','Scott','Torres','Nguyen','Hill','Flores',
        'Green','Adams','Nelson','Baker','Hall','Rivera','Campbell','Mitchell','Carter','Roberts'];
BEGIN
    INSERT INTO roles (id, name, description) VALUES
        (1, 'ADMIN',    'System Administrator with full management and audit privileges'),
        (2, 'MANAGER',  'Bank Branch Manager with operational review and override authority'),
        (3, 'CUSTOMER', 'Standard Banking Customer with personal account and transfer access')
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO users (id, username, password, email, first_name, last_name, version)
    SELECT gen_random_uuid(),
           'user_' || lpad(i::text, 4, '0'),
           v_hash,
           'user_' || lpad(i::text, 4, '0') || '@example.com',
           random_array_element(first_names),
           random_array_element(last_names),
           0
    FROM generate_series(1, 1000) AS i
    ON CONFLICT (username) DO NOTHING;

    INSERT INTO user_roles (user_id, role_id)
    SELECT id, 3 FROM users WHERE username LIKE 'user\_%'
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Users complete. Total users: %', (SELECT count(*) FROM users);
END;
$$;

-- ============================================================
-- ACCOUNT_DB
-- ============================================================
CREATE OR REPLACE PROCEDURE setup_account_types()
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO account_types (type_code, name, min_opening_balance, daily_transfer_limit, is_active) VALUES
        ('SAVING',        'Savings Account',            100.00,  25000.00, TRUE),
        ('CURRENT',       'Current Checking Account',   500.00, 100000.00, TRUE),
        ('BUSINESS',      'Business Corporate Account', 1000.00, 500000.00, TRUE),
        ('SALARY',        'Salary Account',             0.00,    50000.00, TRUE),
        ('FIXED_DEPOSIT', 'Fixed Term Deposit Account', 1000.00,     0.00, TRUE)
    ON CONFLICT (type_code) DO NOTHING;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_accounts_for_user(p_user_id uuid, p_account_count int DEFAULT 2)
LANGUAGE plpgsql AS $$
DECLARE
    v_balance numeric;
    v_reserved numeric;
    arr_types    varchar[] := ARRAY['SAVING','CURRENT','SALARY','BUSINESS','FIXED_DEPOSIT'];
    arr_statuses varchar[] := ARRAY['ACTIVE','ACTIVE','ACTIVE','ACTIVE','INACTIVE','FROZEN'];
    i int;
BEGIN
    FOR i IN 1..p_account_count LOOP
        v_balance  := round((random() * 50000 + 100)::numeric, 2);
        v_reserved := round((random() * 5000)::numeric, 2);
        IF v_balance < v_reserved THEN v_balance := v_reserved + 100; END IF;

        INSERT INTO accounts (id, account_no, user_id, account_type, account_status,
                              balance, reserved_balance, created_at, updated_at, created_by, updated_by, version)
        VALUES (gen_random_uuid(), generate_account_no(), p_user_id,
                random_array_element(arr_types), random_array_element(arr_statuses),
                v_balance, v_reserved, random_timestamp(730), now(), p_user_id, p_user_id, 0)
        ON CONFLICT (account_no) DO NOTHING;
    END LOOP;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_all_accounts()
LANGUAGE plpgsql AS $$
DECLARE
    v_user_id uuid;
    v_n int := 0;
BEGIN
    CALL setup_account_types();
    FOR v_user_id IN SELECT id FROM fdw_users LOOP
        CALL generate_accounts_for_user(v_user_id, 1 + floor(random() * 3)::int);
        v_n := v_n + 1;
        IF v_n % 250 = 0 THEN RAISE NOTICE '  accounts: processed % users', v_n; END IF;
    END LOOP;
    RAISE NOTICE 'Accounts complete. Total accounts: %', (SELECT count(*) FROM accounts);
END;
$$;

-- ============================================================
-- TRANSACTION_DB
-- (uses temp table acct_cache created by generate_all_transactions)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_transaction_for_account(
    p_account_no varchar, p_user_id uuid, p_account_type varchar,
    p_pattern varchar, p_amount numeric, p_txn_date timestamptz,
    p_balance numeric DEFAULT 0,
    p_fraud_score int DEFAULT 0, p_rejection_reason varchar DEFAULT NULL)
LANGUAGE plpgsql AS $$
DECLARE
    v_txn_id   uuid := gen_random_uuid();
    v_saga_id  uuid := gen_random_uuid();
    v_type     varchar;
    v_status   varchar;
    v_desc     varchar;
    v_receiver varchar;
    v_balance_after numeric;
    v_saga_state varchar;
BEGIN
    CASE
        WHEN p_pattern = 'SALARY_DEPOSIT' THEN
            v_type := 'CREDIT'; v_status := 'COMPLETED'; v_desc := 'Monthly salary deposit from employer';
        WHEN p_pattern = 'EXPENSE' THEN
            v_type := 'DEBIT'; v_status := 'COMPLETED';
            v_desc := random_array_element(ARRAY['Grocery shopping','Utility bill payment','Rent payment','Restaurant dining',
                'Online shopping','Fuel purchase','Pharmacy','Entertainment','Clothing','Home supplies']);
        WHEN p_pattern = 'SAVINGS' THEN
            v_type := 'CREDIT'; v_status := 'COMPLETED'; v_desc := 'Monthly savings deposit';
        WHEN p_pattern = 'TRANSFER' THEN
            v_type := 'TRANSFER'; v_status := 'COMPLETED'; v_desc := 'Transfer to another account';
        WHEN p_pattern LIKE 'FRAUD\_%' THEN
            v_type := 'TRANSFER'; v_status := 'REJECTED_FRAUD'; v_desc := 'Suspicious transfer to external account';
        ELSE
            v_type := 'DEBIT'; v_status := 'COMPLETED'; v_desc := 'Transaction';
    END CASE;

    IF v_type = 'TRANSFER' THEN
        SELECT account_no INTO v_receiver FROM acct_cache
        WHERE user_id <> p_user_id ORDER BY random() LIMIT 1;
    END IF;

    IF v_status = 'COMPLETED' THEN
        v_balance_after := CASE WHEN v_type IN ('DEBIT','WITHDRAWAL','TRANSFER')
                                THEN p_balance - p_amount ELSE p_balance + p_amount END;
    END IF;

    v_saga_state := CASE v_status WHEN 'COMPLETED' THEN 'COMPLETED'
                                  WHEN 'REJECTED_FRAUD' THEN 'FRAUD_CHECK'
                                  ELSE 'FAILED' END;

    INSERT INTO transactions (id, user_id, reference_no, account_no, receiver_account_no,
            transaction_type, status, account_type, amount, balance_after,
            fraud_score, rejection_reasons, description, transaction_date,
            saga_id, saga_step, saga_state, created_at, updated_at, created_by, updated_by, version)
    VALUES (v_txn_id, p_user_id, generate_reference_no(), p_account_no, v_receiver,
            v_type, v_status, p_account_type, p_amount, v_balance_after,
            p_fraud_score, p_rejection_reason, v_desc, p_txn_date,
            v_saga_id, 0, v_saga_state, p_txn_date, p_txn_date, p_user_id, p_user_id, 0);

    -- NOTE: sagas.id = saga id, sagas.transaction_id = transaction id (was swapped before)
    INSERT INTO sagas (id, transaction_id, saga_state, error_message, completed_at,
                       created_at, updated_at, created_by, updated_by, version)
    VALUES (v_saga_id, v_txn_id, v_saga_state,
            CASE v_status WHEN 'REJECTED_FRAUD' THEN p_rejection_reason
                          WHEN 'FAILED' THEN 'Transaction failed during processing' END,
            p_txn_date + interval '1 minute',
            p_txn_date, p_txn_date, p_user_id, p_user_id, 0);

    INSERT INTO saga_step_executions (id, saga_id, step_name, step_status, attempt_count,
                                      payload, error_message, executed_at)
    SELECT gen_random_uuid(), v_saga_id, s.step_name,
           CASE WHEN v_status = 'FAILED' THEN 'FAILED'
                WHEN v_status = 'REJECTED_FRAUD' AND s.step_name = 'FRAUD_CHECK' THEN 'FAILED'
                ELSE 'SUCCESS' END,
           1,
           jsonb_build_object('transaction_id', v_txn_id, 'amount', p_amount, 'account_no', p_account_no)::text,
           CASE WHEN v_status = 'REJECTED_FRAUD' AND s.step_name = 'FRAUD_CHECK' THEN p_rejection_reason
                WHEN v_status = 'FAILED' THEN 'Processing error' END,
           p_txn_date + s.step_order * interval '1 second'
    FROM (VALUES (1,'RESERVE_BALANCE'),(2,'FRAUD_CHECK'),(3,'UPDATE_BALANCE'),(4,'COMPLETE'))
         AS s(step_order, step_name)
    ON CONFLICT (saga_id, step_name) DO NOTHING;

    INSERT INTO processed_transactions (id, transaction_id, saga_id, account_no, operation_type, amount,
            result_status, result_message, created_at, updated_at, created_by, updated_by, version)
    VALUES (gen_random_uuid(), v_txn_id, v_saga_id, p_account_no,
            CASE WHEN v_type IN ('DEBIT','WITHDRAWAL','TRANSFER') THEN 'DEBIT'
                 WHEN v_type IN ('CREDIT','DEPOSIT') THEN 'CREDIT' ELSE 'RESERVE' END,
            p_amount,
            CASE WHEN v_status = 'COMPLETED' THEN 'SUCCESS' ELSE 'FAILURE' END,
            CASE v_status WHEN 'REJECTED_FRAUD' THEN p_rejection_reason
                          WHEN 'FAILED' THEN 'Transaction processing failed' END,
            p_txn_date, p_txn_date, p_user_id, p_user_id, 0)
    ON CONFLICT (transaction_id, saga_id, operation_type) DO NOTHING;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_transactions_for_account(
    p_account_no varchar, p_user_id uuid, p_account_type varchar, p_balance numeric)
LANGUAGE plpgsql AS $$
DECLARE
    v_amount numeric;
    v_date   timestamptz;
    i int;
BEGIN
    IF p_account_type = 'SALARY' THEN
        FOR i IN 1..24 LOOP
            v_amount := round((random() * 3000 + 3000)::numeric, 2);
            v_date   := now() - (24 - i) * interval '1 month' - (random() * 5) * interval '1 day';
            CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'SALARY_DEPOSIT', v_amount, v_date, p_balance);
        END LOOP;
    END IF;

    IF p_account_type IN ('SAVING','CURRENT','SALARY') THEN
        FOR i IN 1..104 LOOP
            v_amount := round((random() * 200 + 20)::numeric, 2);
            v_date   := now() - (104 - i) * interval '1 week' - (random() * 6) * interval '1 day';
            CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'EXPENSE', v_amount, v_date, p_balance);
        END LOOP;
    END IF;

    IF p_account_type = 'SAVING' THEN
        FOR i IN 1..24 LOOP
            v_amount := round((random() * 500 + 100)::numeric, 2);
            v_date   := now() - (24 - i) * interval '1 month' - (random() * 10) * interval '1 day';
            CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'SAVINGS', v_amount, v_date, p_balance);
        END LOOP;
    END IF;

    IF p_account_type IN ('CURRENT','SAVING','BUSINESS') THEN
        FOR i IN 1..8 LOOP
            v_amount := round((random() * 2000 + 500)::numeric, 2);
            v_date   := now() - (8 - i) * interval '3 months' - (random() * 30) * interval '1 day';
            CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'TRANSFER', v_amount, v_date, p_balance);
        END LOOP;
    END IF;

    -- Fraud patterns (rare)
    IF random() < 0.02 THEN
        CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_HIGH_VALUE',
            round((random() * 50000 + 10000)::numeric, 2), now() - (random() * 30) * interval '1 day', p_balance,
            85 + floor(random() * 15)::int,
            'High-value transfer to newly created account; unusual geographic location; velocity anomaly');
    END IF;
    IF random() < 0.015 THEN
        CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_VELOCITY',
            round((random() * 5000 + 1000)::numeric, 2), now() - (random() * 7) * interval '1 day', p_balance,
            70 + floor(random() * 20)::int,
            'Rapid successive transactions; multiple accounts targeted; automated pattern detected');
    END IF;
    IF random() < 0.01 THEN
        -- genuinely between 02:00 and 06:00
        CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_UNUSUAL_HOURS',
            round((random() * 10000 + 2000)::numeric, 2),
            date_trunc('day', now() - (1 + random() * 14) * interval '1 day') + (2 + random() * 4) * interval '1 hour',
            p_balance, 60 + floor(random() * 25)::int,
            'Transaction at unusual hours (2-6 AM); new device; location mismatch');
    END IF;
    IF random() < 0.005 THEN
        CALL generate_transaction_for_account(p_account_no, p_user_id, p_account_type, 'FRAUD_ACCOUNT_TAKEOVER',
            round((random() * 25000 + 5000)::numeric, 2), now() - (random() * 21) * interval '1 day', p_balance,
            90 + floor(random() * 10)::int,
            'Suspected account takeover; password reset followed by large transfer; new beneficiary added');
    END IF;
END;
$$;

CREATE OR REPLACE PROCEDURE generate_all_transactions()
LANGUAGE plpgsql AS $$
DECLARE
    r record;
    v_total int;
    v_n int := 0;
    v_t0 timestamptz := clock_timestamp();
BEGIN
    -- ONE remote query; everything after is local
    DROP TABLE IF EXISTS acct_cache;
    CREATE TEMP TABLE acct_cache AS
        SELECT account_no, user_id, account_type, balance
        FROM fdw_accounts WHERE account_status = 'ACTIVE';
    CREATE INDEX ON acct_cache (user_id);
    ANALYZE acct_cache;

    SELECT count(*) INTO v_total FROM acct_cache;
    RAISE NOTICE 'Generating transactions for % active accounts...', v_total;

    FOR r IN SELECT * FROM acct_cache LOOP
        CALL generate_transactions_for_account(r.account_no, r.user_id, r.account_type, r.balance);
        v_n := v_n + 1;
        IF v_n % 100 = 0 THEN
            RAISE NOTICE '  %/% accounts (%.0f%%)  elapsed %',
                v_n, v_total, 100.0 * v_n / v_total,
                to_char(clock_timestamp() - v_t0, 'HH24:MI:SS');
        END IF;
    END LOOP;

    RAISE NOTICE 'Transactions complete. Total: % (took %)',
        (SELECT count(*) FROM transactions), to_char(clock_timestamp() - v_t0, 'HH24:MI:SS');
END;
$$;

-- ============================================================
-- PAYMENT_DB
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_payment_orders()
LANGUAGE plpgsql AS $$
DECLARE
    v_account_no varchar;
    v_txn_id uuid;
    v_n int := 0;
BEGIN
    FOR v_account_no IN SELECT account_no FROM fdw_accounts WHERE account_status = 'ACTIVE' LOOP
        IF random() < 0.3 THEN
            v_txn_id := NULL;
            IF random() < 0.7 THEN
                SELECT id INTO v_txn_id FROM fdw_transactions
                WHERE account_no = v_account_no AND status = 'COMPLETED' LIMIT 1;
            END IF;

            INSERT INTO payment_orders (id, order_reference, merchant_id, customer_account_no, amount, currency,
                    status, transaction_id, failure_reason, idempotency_key, created_at, updated_at)
            VALUES (gen_random_uuid(), generate_order_reference(), gen_random_uuid(), v_account_no,
                    round((random() * 500 + 10)::numeric, 2), 'USD',
                    random_array_element(ARRAY['CREATED','FRAUD_CHECK','PROCESSING','COMPLETED','DECLINED_FRAUD','FAILED']),
                    v_txn_id,
                    CASE WHEN random() < 0.1 THEN 'Fraud check failed' END,
                    'idem-' || left(md5(random()::text || clock_timestamp()::text), 32),
                    random_timestamp(180), now())
            ON CONFLICT (order_reference) DO NOTHING;
            v_n := v_n + 1;
            IF v_n % 100 = 0 THEN RAISE NOTICE '  % payment orders so far', v_n; END IF;
        END IF;
    END LOOP;
    RAISE NOTICE 'Payment orders: %', v_n;

    INSERT INTO webhook_subscriptions (id, merchant_id, target_url, secret_key, event_types, is_active, created_at)
    SELECT gen_random_uuid(), gen_random_uuid(),
           'https://merchant' || gs || '.example.com/webhooks/payment',
           'whsec_' || left(md5(random()::text || clock_timestamp()::text), 32),
           'payment.completed,payment.failed,payment.refunded', true, random_timestamp(365)
    FROM generate_series(1, 50) AS gs
    ON CONFLICT DO NOTHING;

    INSERT INTO webhook_deliveries (id, subscription_id, event_id, event_type, payload, signature_header,
            http_status_code, response_body, attempt_count, delivery_status, next_retry_at, delivered_at, created_at)
    SELECT gen_random_uuid(), ws.id, generate_event_id(),
           random_array_element(ARRAY['payment.completed','payment.failed','payment.refunded']),
           jsonb_build_object('order_id', generate_order_reference(),
                              'amount', round((random() * 1000)::numeric, 2),
                              'status', 'completed')::text,
           'sha256=' || encode(digest(random()::text || clock_timestamp()::text, 'sha256'), 'hex'),
           CASE WHEN random() < 0.85 THEN 200 ELSE random_array_element(ARRAY[400,401,404,500,502,503]) END,
           CASE WHEN random() < 0.85 THEN 'OK' ELSE '{"error": "Internal server error"}' END,
           1 + floor(random() * 3)::int,
           random_array_element(ARRAY['PENDING','DELIVERED','RETRYING','FAILED']),
           CASE WHEN random() < 0.2 THEN now() + interval '5 minutes' END,
           CASE WHEN random() < 0.8 THEN random_timestamp(30) END,
           random_timestamp(30)
    FROM webhook_subscriptions ws
    CROSS JOIN LATERAL generate_series(1, 10 + floor(random() * 20)::int)
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Payment data complete. Webhook deliveries: %', (SELECT count(*) FROM webhook_deliveries);
END;
$$;

-- ============================================================
-- NOTIFICATION_DB
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_notification_audits(p_count int DEFAULT 5000)
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO notification_audits (id, event_id, source, destination, status, notification_type,
            channel, error_message, attempts, created_at, updated_at, version)
    SELECT gen_random_uuid(), generate_event_id(),
           random_array_element(ARRAY['transaction-service','account-service','fraud-detection','payment-service','user-service']),
           random_array_element(ARRAY['user@example.com','+15551234567','internal','push_token_abc123']),
           random_array_element(ARRAY['QUEUED','PROCESSING','SENT','DELIVERED','FAILED']),
           random_array_element(ARRAY['FRAUD_ALERT','OTP','WELCOME','TXN_SUCCESS','TXN_FAILED']),
           random_array_element(ARRAY['SMS','EMAIL','INTERNAL','PUSH']),
           CASE WHEN random() < 0.1 THEN 'Delivery failed: invalid destination' END,
           1 + floor(random() * 3)::int,
           random_timestamp(365), now(), 0
    FROM generate_series(1, p_count)
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Notification audits: %', (SELECT count(*) FROM notification_audits);
END;
$$;

-- ============================================================
-- VERIFICATION: works in every DB, skips tables that don't exist there
-- ============================================================
CREATE OR REPLACE FUNCTION get_data_summary()
RETURNS TABLE(table_name varchar, record_count bigint) AS $$
DECLARE
    t text;
    c bigint;
BEGIN
    FOREACH t IN ARRAY ARRAY['users','roles','user_roles','account_types','accounts','transactions','sagas',
            'saga_step_executions','processed_transactions','payment_orders','webhook_subscriptions',
            'webhook_deliveries','notification_audits']
    LOOP
        IF to_regclass('public.' || t) IS NOT NULL THEN
            EXECUTE format('SELECT count(*) FROM public.%I', t) INTO c;
            table_name := t;
            record_count := c;
            RETURN NEXT;
        END IF;
    END LOOP;
END;
$$ LANGUAGE plpgsql;