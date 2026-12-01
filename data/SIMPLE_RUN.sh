#!/bin/bash
# ============================================================================
# SIMPLEST WAY: One-click data generation using postgres_fdw (no temp tables)
# ============================================================================
# 1. Edit the lines below with your database details
# 2. Run: chmod +x SIMPLE_RUN.sh && ./SIMPLE_RUN.sh
# ============================================================================

# ===== EDIT THESE 6 LINES ONLY =====
PG_HOST="localhost"
PG_PORT="5432"
PG_USER="postgres"
PG_PASSWORD="your_password_here"
PG_DATABASE_USER="user_db"
PG_DATABASE_ACCOUNT="account_db"
PG_DATABASE_TRANSACTION="transaction_db"
PG_DATABASE_PAYMENT="payment_db"
PG_DATABASE_NOTIFICATION="notification_db"
# ====================================

export PGPASSWORD="$PG_PASSWORD"

echo ""
echo "============================================================"
echo "  FRAUD-SAFE BANKING - ONE-CLICK DATA GENERATOR (FDW)"
echo "============================================================"
echo "Using postgres_fdw for direct cross-database queries"
echo "No temp tables, no CSV export/import needed"
echo ""

command -v psql >/dev/null 2>&1 || { echo "ERROR: psql not found in PATH"; exit 1; }

run_file() { psql -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$1" -f "$2" -v ON_ERROR_STOP=1; }
run_sql()  { psql -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$1" -c "$2" -v ON_ERROR_STOP=1; }

echo "[1/8] Deploying procedures to ALL databases..."
run_file "$PG_DATABASE_USER" 00_master_procedures.sql
run_file "$PG_DATABASE_ACCOUNT" 00_master_procedures.sql
run_file "$PG_DATABASE_TRANSACTION" 00_master_procedures.sql
run_file "$PG_DATABASE_PAYMENT" 00_master_procedures.sql
run_file "$PG_DATABASE_NOTIFICATION" 00_master_procedures.sql

echo "[2/8] Setting up FDW in account_db (connects to user_db)..."
run_sql "$PG_DATABASE_ACCOUNT" "CALL setup_fdw_account_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_USER', '$PG_USER', '$PG_PASSWORD');"

echo "[3/8] Setting up FDW in transaction_db (connects to account_db)..."
run_sql "$PG_DATABASE_TRANSACTION" "CALL setup_fdw_transaction_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_ACCOUNT', '$PG_USER', '$PG_PASSWORD');"

echo "[4/8] Setting up FDW in payment_db (connects to account_db & transaction_db)..."
run_sql "$PG_DATABASE_PAYMENT" "CALL setup_fdw_payment_db('$PG_HOST', $PG_PORT, '$PG_DATABASE_ACCOUNT', '$PG_DATABASE_TRANSACTION', '$PG_USER', '$PG_PASSWORD');"

echo "[5/8] Generating 1000 users in user_db..."
run_sql "$PG_DATABASE_USER" "CALL generate_all_users();"

echo "[6/8] Generating accounts in account_db (queries user_db via FDW)..."
run_sql "$PG_DATABASE_ACCOUNT" "CALL generate_all_accounts();"

echo "[7/8] Generating transactions in transaction_db (queries account_db via FDW)..."
run_sql "$PG_DATABASE_TRANSACTION" "CALL generate_all_transactions();"

echo "[8/8] Generating payments in payment_db (queries account_db & transaction_db via FDW)..."
run_sql "$PG_DATABASE_PAYMENT" "CALL generate_payment_orders();"

echo "[9/9] Generating notifications in notification_db..."
run_sql "$PG_DATABASE_NOTIFICATION" "CALL generate_notification_audits(5000);"

echo ""
echo "============================================================"
echo "  DONE! All 5 databases populated via direct FDW queries."
echo "============================================================"
echo ""
echo "Verify with:"
echo "  psql -d $PG_DATABASE_USER -c \"SELECT * FROM get_data_summary();\""
echo "  psql -d $PG_DATABASE_ACCOUNT -c \"SELECT * FROM get_data_summary();\""
echo "  psql -d $PG_DATABASE_TRANSACTION -c \"SELECT * FROM get_data_summary();\""
echo "  psql -d $PG_DATABASE_PAYMENT -c \"SELECT * FROM get_data_summary();\""
echo "  psql -d $PG_DATABASE_NOTIFICATION -c \"SELECT * FROM get_data_summary();\""
echo ""