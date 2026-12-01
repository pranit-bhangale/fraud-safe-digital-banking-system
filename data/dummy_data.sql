CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS postgres_fdw;

-- ============================================================
-- HELPERS (all VOLATILE because they use random())
-- ============================================================
CREATE OR REPLACE FUNCTION random_timestamp(days_back int)
RETURNS timestamptz AS $$
    SELECT now() - (random() * days_back) * interval '1 day';
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_reference_no()
RETURNS varchar AS $$
    SELECT 'TXN-' || upper(left(replace(gen_random_uuid()::text, '-', ''), 16));
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_order_reference()
RETURNS varchar AS $$
    SELECT 'ORD-' || upper(left(replace(gen_random_uuid()::text, '-', ''), 16));
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION generate_event_id()
RETURNS varchar AS $$
    SELECT 'evt-' || upper(left(replace(gen_random_uuid()::text, '-', ''), 16));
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
    p_user_db text DEFAULT 'user_db', p_transaction_db text DEFAULT 'transaction_db',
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
    DROP FOREIGN TABLE IF EXISTS fdw_users;
    CREATE FOREIGN TABLE fdw_users (id uuid, username varchar(50), email varchar(255))
        SERVER user_server OPTIONS (schema_name 'public', table_name 'users');

    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'transaction_server') THEN
        EXECUTE format('CREATE SERVER transaction_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_transaction_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'transaction_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER transaction_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    DROP FOREIGN TABLE IF EXISTS fdw_transactions;
    CREATE FOREIGN TABLE fdw_transactions (
        id uuid, user_id uuid, account_no varchar(50), transaction_type varchar(20),
        status varchar(30), amount numeric(19,2), rejection_reasons varchar(500),
        saga_id uuid, transaction_date timestamptz)
        SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions');

    RAISE NOTICE 'FDW ready: account_db -> user_db, transaction_db';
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
    DROP FOREIGN TABLE IF EXISTS fdw_accounts;
    CREATE FOREIGN TABLE fdw_accounts (
        account_no varchar(20), user_id uuid, account_type varchar(20),
        account_status varchar(20), balance numeric(19,2))
        SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');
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
    DROP FOREIGN TABLE IF EXISTS fdw_accounts;
    CREATE FOREIGN TABLE fdw_accounts (account_no varchar(20), user_id uuid, account_status varchar(20))
        SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');

    IF NOT EXISTS (SELECT 1 FROM pg_foreign_server WHERE srvname = 'transaction_server') THEN
        EXECUTE format('CREATE SERVER transaction_server FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, dbname %L, port %L)',
                       p_host, p_transaction_db, p_port::text);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_user_mappings WHERE srvname = 'transaction_server' AND usename = CURRENT_USER) THEN
        EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER transaction_server OPTIONS (user %L, password %L)',
                       p_user, p_password);
    END IF;
    DROP FOREIGN TABLE IF EXISTS fdw_transactions;
    CREATE FOREIGN TABLE fdw_transactions (id uuid, account_no varchar(50), status varchar(30))
        SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions');

    RAISE NOTICE 'FDW ready: payment_db -> account_db, transaction_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_notification_db(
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
    DROP FOREIGN TABLE IF EXISTS fdw_users;
    CREATE FOREIGN TABLE fdw_users (id uuid, username varchar(50), email varchar(255))
        SERVER user_server OPTIONS (schema_name 'public', table_name 'users');
    RAISE NOTICE 'FDW ready: notification_db -> user_db';
END;
$$;

-- ============================================================
-- USER_DB (1,000 users in one set-based batch)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_all_users(p_user_count int DEFAULT 1000)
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
           first_names[1 + floor(random() * array_length(first_names, 1))::int],
           last_names[1 + floor(random() * array_length(last_names, 1))::int],
           0
    FROM generate_series(1, p_user_count) AS i
    ON CONFLICT (username) DO NOTHING;

    INSERT INTO user_roles (user_id, role_id)
    SELECT id, 3 FROM users WHERE username LIKE 'user\_%'
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Users complete. Total users: %', (SELECT count(*) FROM users);
END;
$$;

-- ============================================================
-- ACCOUNT_DB (Set-based account generation + processed_transactions)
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

CREATE OR REPLACE PROCEDURE generate_all_accounts()
LANGUAGE plpgsql AS $$
DECLARE
    arr_types    varchar[] := ARRAY['SAVING','CURRENT','SALARY','BUSINESS','FIXED_DEPOSIT'];
    arr_statuses varchar[] := ARRAY['ACTIVE','ACTIVE','ACTIVE','ACTIVE','INACTIVE','FROZEN'];
    v_offset     bigint;
BEGIN
    CALL setup_account_types();
    SELECT COALESCE(count(*), 0) INTO v_offset FROM accounts;

    WITH user_slots AS (
        SELECT u.id AS user_id,
               gs AS slot,
               row_number() OVER (ORDER BY u.id, gs) + v_offset AS seq_no
        FROM fdw_users u
        CROSS JOIN LATERAL generate_series(1, 1 + floor(random() * 3)::int) AS gs
    ),
    prepared AS (
        SELECT user_id,
               'ACC-' || lpad((1000000000 + seq_no)::text, 10, '0') AS account_no,
               arr_types[1 + floor(random() * array_length(arr_types, 1))::int] AS account_type,
               arr_statuses[1 + floor(random() * array_length(arr_statuses, 1))::int] AS account_status,
               round((random() * 50000 + 1000)::numeric, 2) AS balance,
               round((random() * 500)::numeric, 2) AS reserved_balance,
               random_timestamp(730) AS created_at
        FROM user_slots
    )
    INSERT INTO accounts (id, account_no, user_id, account_type, account_status,
                          balance, reserved_balance, created_at, updated_at, created_by, updated_by, version)
    SELECT gen_random_uuid(),
           account_no,
           user_id,
           account_type,
           account_status,
           GREATEST(balance, reserved_balance + 100),
           reserved_balance,
           created_at,
           now(),
           user_id,
           user_id,
           0
    FROM prepared
    ON CONFLICT (account_no) DO NOTHING;

    RAISE NOTICE 'Accounts complete. Total accounts: %', (SELECT count(*) FROM accounts);
END;
$$;

CREATE OR REPLACE PROCEDURE generate_processed_transactions()
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO processed_transactions (
        id, transaction_id, saga_id, user_id, account_no, operation_type, amount,
        result_status, result_message, created_at, updated_at, created_by, updated_by, version)
    SELECT gen_random_uuid(),
           t.id,
           t.saga_id,
           t.user_id,
           t.account_no,
           CASE WHEN t.transaction_type IN ('DEBIT','WITHDRAWAL','TRANSFER') THEN 'DEBIT'
                ELSE 'CREDIT' END,
           t.amount,
           CASE WHEN t.status = 'COMPLETED' THEN 'SUCCESS' ELSE 'FAILURE' END,
           CASE WHEN t.status = 'COMPLETED' THEN 'Balance operation executed successfully'
                WHEN t.status = 'REJECTED_FRAUD' THEN COALESCE(t.rejection_reasons, 'Rejected by fraud detection')
                ELSE 'Transaction processing failed' END,
           t.transaction_date,
           t.transaction_date,
           t.user_id,
           t.user_id,
           0
    FROM fdw_transactions t
    WHERE t.saga_id IS NOT NULL
    ON CONFLICT (transaction_id, saga_id, operation_type) DO NOTHING;

    RAISE NOTICE 'Processed transactions complete. Total: %', (SELECT count(*) FROM processed_transactions);
END;
$$;

-- ============================================================
-- TRANSACTION_DB (Set-based bulk generation for ~50K+ txns, sagas, steps)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_all_transactions()
LANGUAGE plpgsql AS $$
DECLARE
    v_t0       timestamptz := clock_timestamp();
    v_acct_arr varchar[];
    v_acct_len int;
BEGIN
    DROP TABLE IF EXISTS acct_cache;
    CREATE TEMP TABLE acct_cache AS
        SELECT account_no, user_id, account_type, balance
        FROM fdw_accounts
        WHERE account_status = 'ACTIVE';

    SELECT array_agg(account_no)
    INTO v_acct_arr
    FROM acct_cache;

    v_acct_len := COALESCE(array_length(v_acct_arr, 1), 0);
    IF v_acct_len = 0 THEN
        RAISE NOTICE 'No active accounts found; skipping transaction generation.';
        RETURN;
    END IF;

    RAISE NOTICE 'Generating transactions in bulk for % active accounts...', v_acct_len;

    DROP TABLE IF EXISTS tmp_generated_txns;
    CREATE TEMP TABLE tmp_generated_txns AS
    WITH raw_txns AS (
        -- 1. SALARY_DEPOSIT (24/month for SALARY accounts)
        SELECT a.user_id, a.account_no, a.account_type, a.balance,
               'CREDIT'::varchar AS transaction_type,
               'COMPLETED'::varchar AS status,
               round((random() * 3000 + 3000)::numeric, 2) AS amount,
               0 AS fraud_score,
               NULL::varchar AS rejection_reasons,
               'Monthly salary deposit from employer'::varchar AS description,
               now() - (24 - i) * interval '1 month' - (random() * 5) * interval '1 day' AS txn_date,
               NULL::varchar AS receiver_account_no
        FROM acct_cache a
        CROSS JOIN generate_series(1, 24) AS i
        WHERE a.account_type = 'SALARY'

        UNION ALL

        -- 2. EXPENSE (40 weekly/bi-weekly debits for SAVING/CURRENT/SALARY)
        SELECT a.user_id, a.account_no, a.account_type, a.balance,
               'DEBIT'::varchar,
               'COMPLETED'::varchar,
               round((random() * 200 + 20)::numeric, 2),
               0,
               NULL::varchar,
               (ARRAY['Grocery shopping','Utility bill payment','Rent payment','Restaurant dining',
                      'Online shopping','Fuel purchase','Pharmacy','Entertainment','Clothing','Home supplies'])
                   [1 + floor(random() * 10)::int],
               now() - (40 - i) * interval '1 week' - (random() * 6) * interval '1 day',
               NULL::varchar
        FROM acct_cache a
        CROSS JOIN generate_series(1, 40) AS i
        WHERE a.account_type IN ('SAVING','CURRENT','SALARY')

        UNION ALL

        -- 3. SAVINGS deposits (12/month for SAVING accounts)
        SELECT a.user_id, a.account_no, a.account_type, a.balance,
               'CREDIT'::varchar,
               'COMPLETED'::varchar,
               round((random() * 500 + 100)::numeric, 2),
               0,
               NULL::varchar,
               'Monthly savings deposit'::varchar,
               now() - (12 - i) * interval '1 month' - (random() * 10) * interval '1 day',
               NULL::varchar
        FROM acct_cache a
        CROSS JOIN generate_series(1, 12) AS i
        WHERE a.account_type = 'SAVING'

        UNION ALL

        -- 4. TRANSFERs (6 per CURRENT/SAVING/BUSINESS account)
        SELECT a.user_id, a.account_no, a.account_type, a.balance,
               'TRANSFER'::varchar,
               'COMPLETED'::varchar,
               round((random() * 1500 + 100)::numeric, 2),
               0,
               NULL::varchar,
               'Transfer to another account'::varchar,
               now() - (6 - i) * interval '2 months' - (random() * 20) * interval '1 day',
               v_acct_arr[1 + floor(random() * v_acct_len)::int]
        FROM acct_cache a
        CROSS JOIN generate_series(1, 6) AS i
        WHERE a.account_type IN ('CURRENT','SAVING','BUSINESS')

        UNION ALL

        -- 5. Fraud patterns (~5% across active accounts)
        SELECT a.user_id, a.account_no, a.account_type, a.balance,
               'TRANSFER'::varchar,
               'REJECTED_FRAUD'::varchar,
               round((random() * 40000 + 10000)::numeric, 2),
               85 + floor(random() * 15)::int,
               'High-value transfer to newly created account; velocity anomaly'::varchar,
               'Suspicious transfer to external account'::varchar,
               now() - (random() * 30) * interval '1 day',
               v_acct_arr[1 + floor(random() * v_acct_len)::int]
        FROM acct_cache a
        WHERE random() < 0.05
    )
    SELECT gen_random_uuid() AS txn_id,
           gen_random_uuid() AS saga_id,
           user_id,
           generate_reference_no() AS reference_no,
           account_no,
           CASE WHEN receiver_account_no = account_no THEN NULL ELSE receiver_account_no END AS receiver_account_no,
           transaction_type,
           status,
           account_type,
           amount,
           CASE WHEN status = 'COMPLETED' THEN
               CASE WHEN transaction_type IN ('DEBIT','WITHDRAWAL','TRANSFER')
                    THEN GREATEST(balance - amount, 0.00)
                    ELSE balance + amount END
           ELSE NULL END AS balance_after,
           fraud_score,
           rejection_reasons,
           description,
           txn_date,
           CASE status WHEN 'COMPLETED' THEN 'COMPLETED'
                       WHEN 'REJECTED_FRAUD' THEN 'ROLLED_BACK'
                       ELSE 'FAILED' END AS saga_state
    FROM raw_txns;

    INSERT INTO transactions (
        id, user_id, reference_no, account_no, receiver_account_no,
        transaction_type, status, account_type, amount, balance_after,
        fraud_score, rejection_reasons, description, transaction_date,
        saga_id, saga_step, saga_state, created_at, updated_at, created_by, updated_by, version)
    SELECT txn_id, user_id, reference_no, account_no, receiver_account_no,
           transaction_type, status, account_type, amount, balance_after,
           fraud_score, rejection_reasons, description, txn_date,
           saga_id, 0, saga_state, txn_date, txn_date, user_id, user_id, 0
    FROM tmp_generated_txns;

    INSERT INTO sagas (
        id, transaction_id, saga_state, error_message, completed_at,
        created_at, updated_at, created_by, updated_by, version)
    SELECT saga_id,
           txn_id,
           saga_state,
           CASE WHEN status = 'REJECTED_FRAUD' THEN rejection_reasons
                WHEN status = 'FAILED' THEN 'Transaction failed during processing'
                ELSE NULL END,
           txn_date + interval '1 minute',
           txn_date,
           txn_date,
           user_id,
           user_id,
           0
    FROM tmp_generated_txns;

    INSERT INTO saga_step_executions (
        id, saga_id, step_name, step_status, attempt_count,
        payload, error_message, executed_at)
    SELECT gen_random_uuid(),
           t.saga_id,
           s.step_name,
           CASE WHEN t.status = 'FAILED' THEN 'FAILED'
                WHEN t.status = 'REJECTED_FRAUD' AND s.step_name = 'FRAUD_CHECK' THEN 'FAILED'
                ELSE 'SUCCESS' END,
           1,
           jsonb_build_object('transaction_id', t.txn_id, 'amount', t.amount, 'account_no', t.account_no)::text,
           CASE WHEN t.status = 'REJECTED_FRAUD' AND s.step_name = 'FRAUD_CHECK' THEN t.rejection_reasons
                WHEN t.status = 'FAILED' THEN 'Processing error'
                ELSE NULL END,
           t.txn_date + s.step_order * interval '1 second'
    FROM tmp_generated_txns t
    CROSS JOIN (VALUES (1,'RESERVE_BALANCE'),(2,'FRAUD_CHECK'),(3,'UPDATE_BALANCE'),(4,'COMPLETE'))
               AS s(step_order, step_name)
    ON CONFLICT (saga_id, step_name) DO NOTHING;

    DROP TABLE IF EXISTS tmp_generated_txns;
    RAISE NOTICE 'Transactions complete. Total: % (took %)',
        (SELECT count(*) FROM transactions), to_char(clock_timestamp() - v_t0, 'HH24:MI:SS');
END;
$$;

-- ============================================================
-- PAYMENT_DB (user_id tracked on payment_orders & webhook_subscriptions)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_payment_orders()
LANGUAGE plpgsql AS $$
DECLARE
    v_statuses varchar[] := ARRAY['CREATED','FRAUD_CHECK','PROCESSING','COMPLETED','DECLINED_FRAUD','FAILED'];
    v_user_arr uuid[];
    v_user_len int;
BEGIN
    SELECT array_agg(DISTINCT user_id)
    INTO v_user_arr
    FROM fdw_accounts
    WHERE account_status = 'ACTIVE';

    v_user_len := COALESCE(array_length(v_user_arr, 1), 0);
    IF v_user_len = 0 THEN
        RAISE NOTICE 'No active accounts found; skipping payment generation.';
        RETURN;
    END IF;

    INSERT INTO payment_orders (
        id, order_reference, merchant_id, user_id, customer_account_no, amount, currency,
        status, transaction_id, failure_reason, idempotency_key, created_at, updated_at)
    SELECT gen_random_uuid(),
           generate_order_reference(),
           gen_random_uuid(),
           a.user_id,
           a.account_no,
           round((random() * 500 + 10)::numeric, 2),
           'USD',
           v_statuses[1 + floor(random() * array_length(v_statuses, 1))::int],
           tx.id,
           CASE WHEN random() < 0.1 THEN 'Fraud check failed' END,
           'idem-' || left(md5(random()::text || clock_timestamp()::text || a.account_no), 32),
           random_timestamp(180),
           now()
    FROM fdw_accounts a
    LEFT JOIN LATERAL (
        SELECT id FROM fdw_transactions t
        WHERE t.account_no = a.account_no AND t.status = 'COMPLETED'
        LIMIT 1
    ) tx ON random() < 0.7
    WHERE a.account_status = 'ACTIVE'
      AND random() < 0.5
    ON CONFLICT (order_reference) DO NOTHING;

    INSERT INTO webhook_subscriptions (
        id, merchant_id, user_id, target_url, secret_key, event_types, is_active, created_at)
    SELECT gen_random_uuid(),
           gen_random_uuid(),
           v_user_arr[1 + floor(random() * v_user_len)::int],
           'https://merchant' || gs || '.example.com/webhooks/payment',
           'whsec_' || left(md5(random()::text || clock_timestamp()::text || gs), 32),
           'payment.completed,payment.failed,payment.refunded',
           true,
           random_timestamp(365)
    FROM generate_series(1, 50) AS gs
    ON CONFLICT DO NOTHING;

    INSERT INTO webhook_deliveries (
        id, subscription_id, event_id, event_type, payload, signature_header,
        http_status_code, response_body, attempt_count, delivery_status, next_retry_at, delivered_at, created_at)
    SELECT gen_random_uuid(),
           ws.id,
           generate_event_id(),
           (ARRAY['payment.completed','payment.failed','payment.refunded'])[1 + floor(random() * 3)::int],
           jsonb_build_object('order_id', generate_order_reference(),
                              'amount', round((random() * 1000)::numeric, 2),
                              'status', 'completed')::text,
           'sha256=' || encode(digest(random()::text || clock_timestamp()::text, 'sha256'), 'hex'),
           CASE WHEN random() < 0.85 THEN 200 ELSE (ARRAY[400,401,404,500,502,503])[1 + floor(random() * 6)::int] END,
           CASE WHEN random() < 0.85 THEN 'OK' ELSE '{"error": "Internal server error"}' END,
           1 + floor(random() * 3)::int,
           (ARRAY['PENDING','DELIVERED','RETRYING','FAILED'])[1 + floor(random() * 4)::int],
           CASE WHEN random() < 0.2 THEN now() + interval '5 minutes' END,
           CASE WHEN random() < 0.8 THEN random_timestamp(30) END,
           random_timestamp(30)
    FROM webhook_subscriptions ws
    CROSS JOIN LATERAL generate_series(1, 10 + floor(random() * 20)::int)
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Payment data complete. Orders: %, Subscriptions: %, Deliveries: %',
        (SELECT count(*) FROM payment_orders),
        (SELECT count(*) FROM webhook_subscriptions),
        (SELECT count(*) FROM webhook_deliveries);
END;
$$;

-- ============================================================
-- NOTIFICATION_DB (user_id linked to real users via FDW)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_notification_audits(p_count int DEFAULT 5000)
LANGUAGE plpgsql AS $$
DECLARE
    v_user_ids uuid[];
    v_emails   varchar[];
    v_len      int;
BEGIN
    SELECT array_agg(id), array_agg(email)
    INTO v_user_ids, v_emails
    FROM fdw_users;

    v_len := COALESCE(array_length(v_user_ids, 1), 0);

    INSERT INTO notification_audits (
        id, event_id, user_id, source, destination, status, notification_type,
        channel, error_message, attempts, created_at, updated_at, version)
    SELECT gen_random_uuid(),
           generate_event_id(),
           CASE WHEN v_len > 0 THEN v_user_ids[idx] ELSE NULL END,
           (ARRAY['transaction-service','account-service','fraud-detection','payment-service','user-service'])
               [1 + floor(random() * 5)::int],
           CASE WHEN v_len > 0 THEN v_emails[idx] ELSE 'user@example.com' END,
           (ARRAY['QUEUED','PROCESSING','SENT','DELIVERED','FAILED'])[1 + floor(random() * 5)::int],
           (ARRAY['FRAUD_ALERT','OTP','WELCOME','TXN_SUCCESS','TXN_FAILED'])[1 + floor(random() * 5)::int],
           (ARRAY['SMS','EMAIL','INTERNAL','PUSH'])[1 + floor(random() * 4)::int],
           CASE WHEN random() < 0.1 THEN 'Delivery failed: invalid destination' END,
           1 + floor(random() * 3)::int,
           random_timestamp(365),
           now(),
           0
    FROM (
        SELECT gs,
               CASE WHEN v_len > 0 THEN 1 + floor(random() * v_len)::int ELSE 1 END AS idx
        FROM generate_series(1, p_count) AS gs
    ) s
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
