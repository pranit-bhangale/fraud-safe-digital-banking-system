@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

REM ===================== EDIT THESE =====================
set PG_HOST=localhost
set PG_PORT=5432
set PG_USER=postgres
set PG_PASSWORD=postgres
set DB_USER=user_db
set DB_ACCOUNT=account_db
set DB_TRANSACTION=transaction_db
set DB_PAYMENT=payment_db
set DB_NOTIFICATION=notification_db
REM ======================================================

REM libpq env vars -> psql never prompts for a password
set PGHOST=%PG_HOST%
set PGPORT=%PG_PORT%
set PGUSER=%PG_USER%
set PGPASSWORD=%PG_PASSWORD%
set PSQL=psql -q -v ON_ERROR_STOP=1

set START=%TIME%
echo.
echo ============================================================
echo   FRAUD-SAFE BANKING - DATA GENERATOR (postgres_fdw)
echo ============================================================
echo   Host: %PG_HOST%:%PG_PORT%   User: %PG_USER%
echo.

REM ---------- Pre-flight checks ----------
where psql >nul 2>nul || (echo [ERROR] psql not found in PATH & goto :fail)
if not exist dummy_data.sql (echo [ERROR] dummy_data.sql not found in %CD% & goto :fail)

echo [0/11] Checking database connections...
for %%D in (%DB_USER% %DB_ACCOUNT% %DB_TRANSACTION% %DB_PAYMENT% %DB_NOTIFICATION%) do (
    psql -d %%D -tAc "SELECT 1" >nul 2>nul
    if errorlevel 1 (
        echo        [FAIL] cannot connect to %%D  ^(does it exist? is the password correct?^)
        goto :fail
    ) else (
        echo        [ OK ] %%D
    )
)
echo.

REM ---------- 1. Deploy ----------
echo [1/11] Deploying procedures to all 5 databases...
set PGOPTIONS=-c client_min_messages=warning
for %%D in (%DB_USER% %DB_ACCOUNT% %DB_TRANSACTION% %DB_PAYMENT% %DB_NOTIFICATION%) do (
    %PSQL% -d %%D -f dummy_data.sql || goto :fail
    echo        deployed to %%D
)
set PGOPTIONS=
echo.

REM ---------- 2-5. FDW ----------
echo [2/11] FDW: %DB_ACCOUNT% -^> %DB_USER%, %DB_TRANSACTION%
%PSQL% -d %DB_ACCOUNT% -c "CALL setup_fdw_account_db('%PG_HOST%', %PG_PORT%, '%DB_USER%', '%DB_TRANSACTION%', '%PG_USER%', '%PG_PASSWORD%');" || goto :fail

echo [3/11] FDW: %DB_TRANSACTION% -^> %DB_ACCOUNT%
%PSQL% -d %DB_TRANSACTION% -c "CALL setup_fdw_transaction_db('%PG_HOST%', %PG_PORT%, '%DB_ACCOUNT%', '%PG_USER%', '%PG_PASSWORD%');" || goto :fail

echo [4/11] FDW: %DB_PAYMENT% -^> %DB_ACCOUNT%, %DB_TRANSACTION%
%PSQL% -d %DB_PAYMENT% -c "CALL setup_fdw_payment_db('%PG_HOST%', %PG_PORT%, '%DB_ACCOUNT%', '%DB_TRANSACTION%', '%PG_USER%', '%PG_PASSWORD%');" || goto :fail

echo [5/11] FDW: %DB_NOTIFICATION% -^> %DB_USER%
%PSQL% -d %DB_NOTIFICATION% -c "CALL setup_fdw_notification_db('%PG_HOST%', %PG_PORT%, '%DB_USER%', '%PG_USER%', '%PG_PASSWORD%');" || goto :fail
echo.

REM ---------- 6-11. Data ----------
echo [6/11] Generating 1000 users...
%PSQL% -d %DB_USER% -c "CALL generate_all_users(1000);" || goto :fail

echo [7/11] Generating accounts...
%PSQL% -d %DB_ACCOUNT% -c "CALL generate_all_accounts();" || goto :fail

echo [8/11] Generating transactions, sagas, and saga steps...
%PSQL% -d %DB_TRANSACTION% -c "CALL generate_all_transactions();" || goto :fail

echo [9/11] Generating processed transactions in account_db...
%PSQL% -d %DB_ACCOUNT% -c "CALL generate_processed_transactions();" || goto :fail

echo [10/11] Generating payments and webhooks...
%PSQL% -d %DB_PAYMENT% -c "CALL generate_payment_orders();" || goto :fail

echo [11/11] Generating notification audits...
%PSQL% -d %DB_NOTIFICATION% -c "CALL generate_notification_audits(5000);" || goto :fail

REM ---------- Summary ----------
echo.
echo ============================================================
echo   ROW COUNTS
echo ============================================================
for %%D in (%DB_USER% %DB_ACCOUNT% %DB_TRANSACTION% %DB_PAYMENT% %DB_NOTIFICATION%) do (
    echo.
    echo --- %%D ---
    psql -d %%D -c "SELECT * FROM get_data_summary();"
)

echo.
echo ============================================================
echo   DONE   started %START%   finished %TIME%
echo ============================================================
set PGPASSWORD=
pause
exit /b 0

:fail
echo.
echo ============================================================
echo   FAILED - see the error above. Nothing after this step ran.
echo ============================================================
set PGPASSWORD=
pause
exit /b 1
