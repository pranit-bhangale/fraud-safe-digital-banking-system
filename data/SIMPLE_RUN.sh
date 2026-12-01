#!/bin/bash
set -e
cd "$(dirname "$0")"

# ===== EDIT THESE =====
PG_HOST="localhost"
PG_PORT="5432"
PG_USER="postgres"
PG_PASSWORD="your_password_here"
PG_DATABASE_USER="user_db"
PG_DATABASE_ACCOUNT="account_db"
PG_DATABASE_TRANSACTION="transaction_db"
PG_DATABASE_PAYMENT="payment_db"
PG_DATABASE_NOTIFICATION="notification_db"
# ======================

export PGPASSWORD="$PG_PASSWORD"

echo ""
echo "============================================================"
echo "  FRAUD-SAFE BANKING - ONE-CLICK DATA GENERATOR (FDW)"
echo "============================================================"
echo "Using postgres_fdw for direct cross-database queries"
echo ""

command -v psql >/dev/null 2>&1 || { echo "ERROR: psql not found in PATH"; exit 1; }

run_file() { psql -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$1" -f "$2" -v ON_ERROR_STOP=1 -q; }
run_sql()  { psql -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$1" -c "$2" -v ON_ERROR_STOP=1 -q; }

echo "[1/11] Deploying dummy_data.sql to ALL databases..."
for DB in "$PG_DATABASE_USER" "$PG_DATABASE_ACCOUNT" "$PG_DATABASE_TRANSACTION" "$PG_DATABASE_PAYMENT" "$PG_DATABASE_NOTIFICATION"; do
    run_file "$DB" dummy_data.sql
done

echo "[2/11] Setting up FDW in $PG_DATABASE_ACCOUNT..."
run_sql "$PG_DATABASE_ACCOUNT" "CALL setup_fdw_account_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_USER', '$PG_DATABASE_TRANSACTION', '$PG_USER', '$PG_PASSWORD');"

echo "[3/11] Setting up FDW in $PG_DATABASE_TRANSACTION..."
run_sql "$PG_DATABASE_TRANSACTION" "CALL setup_fdw_transaction_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_ACCOUNT', '$PG_USER', '$PG_PASSWORD');"

echo "[4/11] Setting up FDW in $PG_DATABASE_PAYMENT..."
run_sql "$PG_DATABASE_PAYMENT" "CALL setup_fdw_payment_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_ACCOUNT', '$PG_DATABASE_TRANSACTION', '$PG_USER', '$PG_PASSWORD');"

echo "[5/11] Setting up FDW in $PG_DATABASE_NOTIFICATION..."
run_sql "$PG_DATABASE_NOTIFICATION" "CALL setup_fdw_notification_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_USER', '$PG_USER', '$PG_PASSWORD');"

echo "[6/11] Generating 1000 users in $PG_DATABASE_USER..."
run_sql "$PG_DATABASE_USER" "CALL generate_all_users(1000);"

echo "[7/11] Generating accounts in $PG_DATABASE_ACCOUNT..."
run_sql "$PG_DATABASE_ACCOUNT" "CALL generate_all_accounts();"

echo "[8/11] Generating transactions, sagas, and saga steps in $PG_DATABASE_TRANSACTION..."
run_sql "$PG_DATABASE_TRANSACTION" "CALL generate_all_transactions();"

echo "[9/11] Generating processed transactions in $PG_DATABASE_ACCOUNT..."
run_sql "$PG_DATABASE_ACCOUNT" "CALL generate_processed_transactions();"

echo "[10/11] Generating payments and webhooks in $PG_DATABASE_PAYMENT..."
run_sql "$PG_DATABASE_PAYMENT" "CALL generate_payment_orders();"

echo "[11/11] Generating notifications in $PG_DATABASE_NOTIFICATION..."
run_sql "$PG_DATABASE_NOTIFICATION" "CALL generate_notification_audits(5000);"

echo ""
echo "============================================================"
echo "  ROW COUNTS"
echo "============================================================"
for DB in "$PG_DATABASE_USER" "$PG_DATABASE_ACCOUNT" "$PG_DATABASE_TRANSACTION" "$PG_DATABASE_PAYMENT" "$PG_DATABASE_NOTIFICATION"; do
    echo ""
    echo "--- $DB ---"
    psql -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$DB" -c "SELECT * FROM get_data_summary();"
done
