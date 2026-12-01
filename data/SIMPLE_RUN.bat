@echo off
REM ============================================================================
-- SIMPLEST WAY: One-click data generation using postgres_fdw (no temp tables)
-- ============================================================================
-- 1. Edit the SET lines below with your database details
-- 2. Double-click this file to run everything automatically
-- ============================================================================

REM ===== EDIT THESE 6 LINES ONLY =====
set PG_HOST=localhost
set PG_PORT=5432
set PG_USER=postgres
set PG_PASSWORD=your_password_here
set PG_DATABASE_USER=user_db
set PG_DATABASE_ACCOUNT=account_db
set PG_DATABASE_TRANSACTION=transaction_db
set PG_DATABASE_PAYMENT=payment_db
set PG_DATABASE_NOTIFICATION=notification_db
REM ====================================

echo.
echo ============================================================
echo  FRAUD-SAFE BANKING - ONE-CLICK DATA GENERATOR (FDW)
echo ============================================================
echo Using postgres_fdw for direct cross-database queries
echo No temp tables, no CSV export/import needed
echo.

REM Check psql exists
where psql >nul 2>nul
if errorlevel 1 (
    echo ERROR: psql not found in PATH
    echo Install PostgreSQL client tools or add to PATH
    pause
    exit /b 1
)

echo [1/8] Deploying procedures to ALL databases...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_USER% -f 00_master_procedures.sql -v ON_ERROR_STOP=1
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_ACCOUNT% -f 00_master_procedures.sql -v ON_ERROR_STOP=1
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_TRANSACTION% -f 00_master_procedures.sql -v ON_ERROR_STOP=1
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_PAYMENT% -f 00_master_procedures.sql -v ON_ERROR_STOP=1
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_NOTIFICATION% -f 00_master_procedures.sql -v ON_ERROR_STOP=1

echo [2/8] Setting up FDW in account_db (connects to user_db)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_ACCOUNT% -c "CALL setup_fdw_account_db('%PG_HOST%', %PG_PORT%, '%PG_DATABASE_USER%', '%PG_USER%', '%PG_PASSWORD%');" -v ON_ERROR_STOP=1

echo [3/8] Setting up FDW in transaction_db (connects to account_db)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_TRANSACTION% -c "CALL setup_fdw_transaction_db('%PG_HOST%', %PG_PORT%, '%PG_DATABASE_ACCOUNT%', '%PG_USER%', '%PG_PASSWORD%');" -v ON_ERROR_STOP=1

echo [4/8] Setting up FDW in payment_db (connects to account_db & transaction_db)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_PAYMENT% -c "CALL setup_fdw_payment_db('%PG_HOST%', %PG_PORT%, '%PG_DATABASE_ACCOUNT%', '%PG_DATABASE_TRANSACTION%', '%PG_USER%', '%PG_PASSWORD%');" -v ON_ERROR_STOP=1

echo [5/8] Generating 1000 users in user_db...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_USER% -c "CALL generate_all_users();" -v ON_ERROR_STOP=1

echo [6/8] Generating accounts in account_db (queries user_db via FDW)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_ACCOUNT% -c "CALL generate_all_accounts();" -v ON_ERROR_STOP=1

echo [7/8] Generating transactions in transaction_db (queries account_db via FDW)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_TRANSACTION% -c "CALL generate_all_transactions();" -v ON_ERROR_STOP=1

echo [8/8] Generating payments in payment_db (queries account_db & transaction_db via FDW)...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_PAYMENT% -c "CALL generate_payment_orders();" -v ON_ERROR_STOP=1

echo [9/9] Generating notifications in notification_db...
psql -h %PG_HOST% -p %PG_PORT% -U %PG_USER% -d %PG_DATABASE_NOTIFICATION% -c "CALL generate_notification_audits(5000);" -v ON_ERROR_STOP=1

echo.
echo ============================================================
echo  DONE! All 5 databases populated via direct FDW queries.
echo ============================================================
echo.
echo Verify with:
echo   psql -d %PG_DATABASE_USER% -c "SELECT * FROM get_data_summary();"
echo   psql -d %PG_DATABASE_ACCOUNT% -c "SELECT * FROM get_data_summary();"
echo   psql -d %PG_DATABASE_TRANSACTION% -c "SELECT * FROM get_data_summary();"
echo   psql -d %PG_DATABASE_PAYMENT% -c "SELECT * FROM get_data_summary();"
echo   psql -d %PG_DATABASE_NOTIFICATION% -c "SELECT * FROM get_data_summary();"
echo.
pause