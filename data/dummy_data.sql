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
-- DROP AND RECREATE PROCEDURES (ensures fresh state / new signatures)
-- ============================================================
DROP PROCEDURE IF EXISTS generate_all_users;
DROP PROCEDURE IF EXISTS setup_fdw_server;
DROP PROCEDURE IF EXISTS fdw_check;
DROP PROCEDURE IF EXISTS setup_fdw_account_db;
DROP PROCEDURE IF EXISTS setup_fdw_transaction_db;
DROP PROCEDURE IF EXISTS setup_fdw_payment_db;
DROP PROCEDURE IF EXISTS setup_fdw_notification_db;
DROP PROCEDURE IF EXISTS setup_account_types;
DROP PROCEDURE IF EXISTS generate_all_accounts;
DROP PROCEDURE IF EXISTS generate_all_transactions;
DROP PROCEDURE IF EXISTS generate_processed_transactions;
DROP PROCEDURE IF EXISTS generate_payment_orders;
DROP PROCEDURE IF EXISTS generate_notification_audits;
DROP PROCEDURE IF EXISTS analyze_schema;
DROP PROCEDURE IF EXISTS assert_zero;
DROP PROCEDURE IF EXISTS verify_integrity;
DROP PROCEDURE IF EXISTS clean_all_data;

-- ============================================================
-- SCHEMA CONTRACT
-- One place that says "these are the columns the generator writes".
-- analyze_schema() compares it with the REAL schema of whatever DB it runs in.
-- If you add/rename a column in a table, change it here and in the generator.
-- ============================================================
CREATE OR REPLACE FUNCTION generator_column_map()
RETURNS TABLE(tbl text, cols text[]) LANGUAGE sql IMMUTABLE AS $$
    SELECT v.tbl, v.cols FROM (VALUES
      ('roles',                  ARRAY['id','name','description']),
      ('users',                  ARRAY['id','username','password','email','first_name','last_name','version']),
      ('user_roles',             ARRAY['user_id','role_id']),
      ('account_types',          ARRAY['type_code','name','min_opening_balance','daily_transfer_limit','is_active']),
      ('accounts',               ARRAY['id','account_no','user_id','account_type','account_status','balance',
                                       'reserved_balance','created_at','updated_at','created_by','updated_by','version']),
      -- ASSUMED schema; adjust if your table differs
      ('processed_transactions', ARRAY['id','transaction_id','saga_id','user_id','account_no',
                                       'operation_type','result_status','created_at','updated_at']),
      ('transactions',           ARRAY['id','user_id','reference_no','account_no','receiver_account_no','transaction_type',
                                       'status','account_type','amount','balance_after','fraud_score','rejection_reasons',
                                       'description','transaction_date','saga_id','saga_step','saga_state','created_at',
                                       'updated_at','created_by','updated_by','version']),
      ('sagas',                  ARRAY['id','transaction_id','saga_state','error_message','completed_at','created_at',
                                       'updated_at','created_by','updated_by','version']),
      ('saga_step_executions',   ARRAY['id','saga_id','step_name','step_status','attempt_count','payload','error_message',
                                       'executed_at']),
      ('payment_orders',         ARRAY['id','order_reference','merchant_id','user_id','customer_account_no','amount','currency',
                                       'status','transaction_id','failure_reason','idempotency_key','created_at','updated_at']),
      ('webhook_subscriptions',  ARRAY['id','merchant_id','user_id','target_url','secret_key','event_types','is_active','created_at']),
      ('webhook_deliveries',     ARRAY['id','subscription_id','event_id','event_type','payload','signature_header',
                                       'http_status_code','response_body','attempt_count','delivery_status','next_retry_at',
                                       'delivered_at','created_at']),
      ('notification_audits',    ARRAY['id','event_id','user_id','source','destination','status','notification_type',
                                       'channel','error_message','attempts','created_at','updated_at','version'])
    ) AS v(tbl, cols);
$$;

-- Never truncated (migration history)
CREATE OR REPLACE FUNCTION protected_tables() RETURNS text[] LANGUAGE sql IMMUTABLE AS $$
    SELECT ARRAY['flyway_schema_history','databasechangelog','databasechangeloglock','schema_migrations','__EFMigrationsHistory'];
$$;

-- Seed/reference tables: kept by the normal clean, re-seeded idempotently
CREATE OR REPLACE FUNCTION reference_tables() RETURNS text[] LANGUAGE sql IMMUTABLE AS $$
    SELECT ARRAY['roles','account_types'];
$$;

-- ============================================================
-- SCHEMA ANALYSIS (runs BEFORE anything is touched; fails fast)
--  1. every column the generator writes must exist
--  2. no NOT NULL / no-default column may be left unfilled by the generator
--  3. warns about tables the generator does not know about
-- Tables that do not exist in the current DB are skipped, so the same file works in all 5 DBs.
-- ============================================================
CREATE OR REPLACE PROCEDURE analyze_schema()
LANGUAGE plpgsql AS $$
DECLARE
    r          record;
    v_missing  text;
    v_unfilled text;
    v_extra    text;
    v_errors   text := '';
    v_checked  int  := 0;
BEGIN
    FOR r IN
        SELECT m.tbl, m.cols
        FROM generator_column_map() m
        WHERE to_regclass(format('public.%I', m.tbl)) IS NOT NULL
        ORDER BY m.tbl
    LOOP
        v_checked := v_checked + 1;

        SELECT string_agg(c, ', ' ORDER BY c) INTO v_missing
        FROM unnest(r.cols) AS c
        WHERE NOT EXISTS (SELECT 1 FROM information_schema.columns ic
                          WHERE ic.table_schema = 'public'
                            AND ic.table_name = r.tbl
                            AND ic.column_name = c);
        IF v_missing IS NOT NULL THEN
            v_errors := v_errors || format(E'\n  - %s: generator writes column(s) that do not exist: %s', r.tbl, v_missing);
        END IF;

        SELECT string_agg(ic.column_name, ', ' ORDER BY ic.column_name) INTO v_unfilled
        FROM information_schema.columns ic
        WHERE ic.table_schema = 'public'
          AND ic.table_name = r.tbl
          AND ic.is_nullable = 'NO'
          AND ic.column_default IS NULL
          AND ic.is_identity = 'NO'
          AND ic.is_generated = 'NEVER'
          AND ic.column_name <> ALL (r.cols);
        IF v_unfilled IS NOT NULL THEN
            v_errors := v_errors || format(E'\n  - %s: NOT NULL column(s) with no default that the generator does not fill: %s', r.tbl, v_unfilled);
        END IF;
    END LOOP;

    SELECT string_agg(c.relname, ', ' ORDER BY c.relname) INTO v_extra
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r','p')
      AND NOT c.relispartition
      AND c.relname <> ALL (protected_tables())
      AND c.relname NOT IN (SELECT tbl FROM generator_column_map());
    IF v_extra IS NOT NULL THEN
        RAISE NOTICE '[%] tables not covered by the generator (they will be emptied, not filled): %', current_database(), v_extra;
    END IF;

    IF v_errors <> '' THEN
        RAISE EXCEPTION 'Schema analysis FAILED in database "%":%', current_database(), v_errors;
    END IF;
    RAISE NOTICE '[%] schema analysis OK (% generator tables checked)', current_database(), v_checked;
END;
$$;

-- ============================================================
-- FDW SETUP
-- Servers are dropped and recreated every run so a stale host/port from a previous
-- run (e.g. local vs Docker) can never survive. Each target has its own host/port
-- because in Docker the DBs may live in different containers.
-- ============================================================
CREATE OR REPLACE PROCEDURE setup_fdw_server(
    p_name text, p_host text, p_port int, p_db text, p_user text, p_password text)
LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('DROP SERVER IF EXISTS %I CASCADE', p_name);
    EXECUTE format('CREATE SERVER %I FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host %L, port %L, dbname %L)',
                   p_name, p_host, p_port::text, p_db);
    EXECUTE format('CREATE USER MAPPING FOR CURRENT_USER SERVER %I OPTIONS (user %L, password %L)',
                   p_name, p_user, p_password);
END;
$$;

CREATE OR REPLACE PROCEDURE fdw_check(p_table text)
LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('SELECT 1 FROM %I LIMIT 1', p_table);
EXCEPTION WHEN OTHERS THEN
    RAISE EXCEPTION 'FDW check failed for % (%). The FDW host/port must be reachable FROM the Postgres server itself '
                    '(inside Docker: container name + internal port 5432). Also check the password.', p_table, SQLERRM;
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_account_db(
    p_user_host text, p_user_port int, p_user_db text,
    p_txn_host  text, p_txn_port  int, p_txn_db  text,
    p_user text, p_password text)
LANGUAGE plpgsql AS $$
BEGIN
    CALL setup_fdw_server('user_server', p_user_host, p_user_port, p_user_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_users (id uuid, username varchar(50), email varchar(255))
        SERVER user_server OPTIONS (schema_name 'public', table_name 'users');

    CALL setup_fdw_server('transaction_server', p_txn_host, p_txn_port, p_txn_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_transactions (
        id uuid, user_id uuid, account_no bigint, transaction_type varchar(20),
        status varchar(30), amount numeric(19,2), rejection_reasons varchar(500),
        saga_id uuid, transaction_date timestamptz)
        SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions');

    CALL fdw_check('fdw_users');
    CALL fdw_check('fdw_transactions');
    RAISE NOTICE 'FDW ready: account_db -> user_db, transaction_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_transaction_db(
    p_acct_host text, p_acct_port int, p_acct_db text,
    p_user text, p_password text)
LANGUAGE plpgsql AS $$
BEGIN
    CALL setup_fdw_server('account_server', p_acct_host, p_acct_port, p_acct_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_accounts (
        account_no bigint, user_id uuid, account_type varchar(20),
        account_status varchar(20), balance numeric(19,2))
        SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');

    CALL fdw_check('fdw_accounts');
    RAISE NOTICE 'FDW ready: transaction_db -> account_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_payment_db(
    p_acct_host text, p_acct_port int, p_acct_db text,
    p_txn_host  text, p_txn_port  int, p_txn_db  text,
    p_user text, p_password text)
LANGUAGE plpgsql AS $$
BEGIN
    CALL setup_fdw_server('account_server', p_acct_host, p_acct_port, p_acct_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_accounts (account_no bigint, user_id uuid, account_status varchar(20))
        SERVER account_server OPTIONS (schema_name 'public', table_name 'accounts');

    CALL setup_fdw_server('transaction_server', p_txn_host, p_txn_port, p_txn_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_transactions (id uuid, account_no bigint, status varchar(30))
        SERVER transaction_server OPTIONS (schema_name 'public', table_name 'transactions');

    CALL fdw_check('fdw_accounts');
    CALL fdw_check('fdw_transactions');
    RAISE NOTICE 'FDW ready: payment_db -> account_db, transaction_db';
END;
$$;

CREATE OR REPLACE PROCEDURE setup_fdw_notification_db(
    p_user_host text, p_user_port int, p_user_db text,
    p_user text, p_password text)
LANGUAGE plpgsql AS $$
BEGIN
    CALL setup_fdw_server('user_server', p_user_host, p_user_port, p_user_db, p_user, p_password);
    CREATE FOREIGN TABLE fdw_users (id uuid, username varchar(50), email varchar(255))
        SERVER user_server OPTIONS (schema_name 'public', table_name 'users');

    CALL fdw_check('fdw_users');
    RAISE NOTICE 'FDW ready: notification_db -> user_db';
END;
$$;

-- ============================================================
-- USER_DB (users in one set-based batch)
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
               (10000000000000 + seq_no)::bigint AS account_no,  -- 14 digits (ck_accounts_account_no_14_digits)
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

-- ASSUMED schema: processed_transactions(transaction_id uuid, processed_at timestamptz)
CREATE OR REPLACE PROCEDURE generate_processed_transactions()
LANGUAGE plpgsql AS $$
BEGIN
    IF to_regclass('public.processed_transactions') IS NULL THEN
        RAISE NOTICE 'processed_transactions table not found; skipping.';
        RETURN;
    END IF;

    INSERT INTO processed_transactions
        (id, transaction_id, saga_id, user_id, account_no,
         operation_type, result_status, created_at, updated_at)
    SELECT gen_random_uuid(), t.id, t.saga_id, t.user_id, t.account_no,
           CASE t.transaction_type
                WHEN 'CREDIT' THEN 'CREDIT'
                ELSE 'DEBIT'              -- DEBIT, and TRANSFER (debit on the sender's account)
           END,
           'SUCCESS',
           t.transaction_date, t.transaction_date
    FROM fdw_transactions t
    WHERE t.status = 'COMPLETED'
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Processed transactions complete. Total: %',
        (SELECT count(*) FROM processed_transactions);
END;
$$;

-- ============================================================
-- TRANSACTION_DB (set-based bulk generation: txns, sagas, steps)
-- account_no is bigint everywhere (matches the real tables + FDW definitions)
-- ============================================================
CREATE OR REPLACE PROCEDURE generate_all_transactions()
LANGUAGE plpgsql AS $$
DECLARE
    v_t0       timestamptz := clock_timestamp();
    v_acct_arr bigint[];
    v_acct_len int;
BEGIN
    DROP TABLE IF EXISTS acct_cache;
    CREATE TEMP TABLE acct_cache AS
        SELECT account_no, user_id, account_type, balance
        FROM fdw_accounts
        WHERE account_status = 'ACTIVE';

    SELECT array_agg(account_no) INTO v_acct_arr FROM acct_cache;

    v_acct_len := COALESCE(array_length(v_acct_arr, 1), 0);
    IF v_acct_len = 0 THEN
        RAISE EXCEPTION 'No active accounts found via fdw_accounts; run the account step first.';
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
               NULL::bigint AS receiver_account_no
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
                   [1 + floor(random() * 10)::int]::varchar,
               now() - (40 - i) * interval '1 week' - (random() * 6) * interval '1 day',
               NULL::bigint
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
               NULL::bigint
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
    DROP TABLE IF EXISTS acct_cache;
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
        RAISE EXCEPTION 'No active accounts found via fdw_accounts; run the account step first.';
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
           'idem-' || left(md5(random()::text || clock_timestamp()::text || a.account_no::text), 32),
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
    CROSS JOIN LATERAL generate_series(1, 10 + floor(random() * 20)::int) AS d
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
    IF v_len = 0 THEN
        RAISE EXCEPTION 'No users found via fdw_users; run the user step first.';
    END IF;

    INSERT INTO notification_audits (
        id, event_id, user_id, source, destination, status, notification_type,
        channel, error_message, attempts, created_at, updated_at, version)
    SELECT gen_random_uuid(),
           generate_event_id(),
           v_user_ids[idx],
           (ARRAY['transaction-service','account-service','fraud-detection','payment-service','user-service'])
               [1 + floor(random() * 5)::int],
           v_emails[idx],
           (ARRAY['QUEUED','PROCESSING','SENT','DELIVERED','FAILED'])[1 + floor(random() * 5)::int],
           (ARRAY['FRAUD_ALERT','OTP','WELCOME','TXN_SUCCESS','TXN_FAILED'])[1 + floor(random() * 5)::int],
           (ARRAY['SMS','EMAIL','INTERNAL','PUSH'])[1 + floor(random() * 4)::int],
           CASE WHEN random() < 0.1 THEN 'Delivery failed: invalid destination' END,
           1 + floor(random() * 3)::int,
           random_timestamp(365),
           now(),
           0
    FROM (
        SELECT gs, 1 + floor(random() * v_len)::int AS idx
        FROM generate_series(1, p_count) AS gs
    ) s
    ON CONFLICT DO NOTHING;

    RAISE NOTICE 'Notification audits: %', (SELECT count(*) FROM notification_audits);
END;
$$;

-- ============================================================
-- POST-LOAD VERIFICATION (cross-database integrity, via FDW)
-- Any failure raises -> the shell script rolls everything back.
-- Checks only run where the tables exist, so the same call works in all 5 DBs.
-- ============================================================
CREATE OR REPLACE PROCEDURE assert_zero(p_label text, p_sql text)
LANGUAGE plpgsql AS $$
DECLARE
    v bigint;
BEGIN
    EXECUTE p_sql INTO v;
    IF v <> 0 THEN
        RAISE EXCEPTION 'Integrity check FAILED [%] in %: % offending rows', p_label, current_database(), v;
    END IF;
    RAISE NOTICE 'ok: %', p_label;
END;
$$;

CREATE OR REPLACE PROCEDURE verify_integrity()
LANGUAGE plpgsql AS $$
DECLARE
    t text;
    c bigint;
BEGIN
    -- every populated table must actually contain rows
    FOREACH t IN ARRAY ARRAY['users','accounts','transactions','sagas','payment_orders','notification_audits']
    LOOP
        IF to_regclass('public.' || t) IS NOT NULL THEN
            EXECUTE format('SELECT count(*) FROM public.%I', t) INTO c;
            IF c = 0 THEN
                RAISE EXCEPTION 'Integrity check FAILED in %: table % is empty', current_database(), t;
            END IF;
        END IF;
    END LOOP;

    IF to_regclass('public.accounts') IS NOT NULL AND to_regclass('public.fdw_users') IS NOT NULL THEN
        CALL assert_zero('accounts.user_id -> users',
            'SELECT count(*) FROM accounts a WHERE NOT EXISTS (SELECT 1 FROM fdw_users u WHERE u.id = a.user_id)');
    END IF;

    IF to_regclass('public.processed_transactions') IS NOT NULL AND to_regclass('public.fdw_transactions') IS NOT NULL THEN
        CALL assert_zero('processed_transactions -> transactions',
            'SELECT count(*) FROM processed_transactions p WHERE NOT EXISTS (SELECT 1 FROM fdw_transactions t WHERE t.id = p.transaction_id)');
    END IF;

    IF to_regclass('public.transactions') IS NOT NULL AND to_regclass('public.fdw_accounts') IS NOT NULL THEN
        CALL assert_zero('transactions.account_no -> accounts',
            'SELECT count(*) FROM transactions t WHERE NOT EXISTS (SELECT 1 FROM fdw_accounts a WHERE a.account_no = t.account_no)');
        CALL assert_zero('transactions.receiver_account_no -> accounts',
            'SELECT count(*) FROM transactions t WHERE t.receiver_account_no IS NOT NULL AND NOT EXISTS (SELECT 1 FROM fdw_accounts a WHERE a.account_no = t.receiver_account_no)');
    END IF;

    IF to_regclass('public.payment_orders') IS NOT NULL AND to_regclass('public.fdw_accounts') IS NOT NULL THEN
        CALL assert_zero('payment_orders.customer_account_no -> accounts',
            'SELECT count(*) FROM payment_orders p WHERE NOT EXISTS (SELECT 1 FROM fdw_accounts a WHERE a.account_no = p.customer_account_no)');
    END IF;

    IF to_regclass('public.payment_orders') IS NOT NULL AND to_regclass('public.fdw_transactions') IS NOT NULL THEN
        CALL assert_zero('payment_orders.transaction_id -> transactions',
            'SELECT count(*) FROM payment_orders p WHERE p.transaction_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM fdw_transactions t WHERE t.id = p.transaction_id)');
    END IF;

    IF to_regclass('public.notification_audits') IS NOT NULL AND to_regclass('public.fdw_users') IS NOT NULL THEN
        CALL assert_zero('notification_audits.user_id -> users',
            'SELECT count(*) FROM notification_audits n WHERE n.user_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM fdw_users u WHERE u.id = n.user_id)');
    END IF;

    RAISE NOTICE '[%] integrity verification passed', current_database();
END;
$$;

-- ============================================================
-- SUMMARY: works in every DB, skips tables that don't exist there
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

-- ============================================================
-- CLEANUP (schema-driven): empties EVERY base table in public of whichever DB it runs in,
-- discovered from pg_class, so new tables are covered automatically.
--   * migration-history tables are never touched
--   * reference tables (roles, account_types) are kept unless p_include_reference = true
--     (used only by the rollback path, right before restoring a backup)
-- ============================================================
CREATE OR REPLACE PROCEDURE clean_all_data(p_include_reference boolean DEFAULT false)
LANGUAGE plpgsql AS $$
DECLARE
    v_tables text;
BEGIN
    SELECT string_agg(format('%I.%I', n.nspname, c.relname), ', ')
    INTO v_tables
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r','p')
      AND NOT c.relispartition
      AND c.relname <> ALL (protected_tables())
      AND (p_include_reference OR c.relname <> ALL (reference_tables()));

    IF v_tables IS NULL THEN
        RAISE NOTICE 'Nothing to clean in %', current_database();
        RETURN;
    END IF;

    EXECUTE 'TRUNCATE TABLE ' || v_tables || ' RESTART IDENTITY CASCADE';
    RAISE NOTICE 'Cleaned data in %', current_database();
END;
$$;