# Fraud-Safe Banking - Dummy Data Generator (FDW Version)

Generates realistic test data across **5 PostgreSQL databases** using **postgres_fdw** for direct cross-database queries. **No temp tables, no CSV export/import.**

## Files

| File | Purpose |
|------|---------|
| `dummy_data.sql` | All stored procedures + FDW setup (auto-deployed) |
| `SIMPLE_RUN.bat` | **Windows** one-click runner |
| `SIMPLE_RUN.sh` | **Linux/Mac** one-click runner |

---

## How It Works

```
user_db          account_db           transaction_db       payment_db          notification_db
┌─────────┐      ┌─────────────┐      ┌───────────────┐    ┌───────────┐    ┌─────────────────┐
│ users   │◄─────│ fdw_users   │      │               │    │           │    │                 │
│ roles   │  FDW │ accounts    │◄─────│ fdw_accounts  │    │ fdw_accts │    │                 │
│user_roles     │             │  FDW │ transactions  │◄───│fdw_txns   │    │ notification    │
└─────────┘      └─────────────┘      └───────────────┘    └───────────┘    └─────────────────┘
```

Each database directly queries the **actual tables** in other databases via Foreign Data Wrappers.

---

## Quick Start

### 1. Create 5 Databases
```sql
CREATE DATABASE user_db;
CREATE DATABASE account_db;
CREATE DATABASE transaction_db;
CREATE DATABASE payment_db;
CREATE DATABASE notification_db;
```

### 2. Enable Extensions (run in EACH database once)
```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS uuid_ossp;
CREATE EXTENSION IF NOT EXISTS postgres_fdw;
```

### 3. Edit Credentials (6 lines only)

**Windows:** Open `SIMPLE_RUN.bat` and change:
```bat
set PG_HOST=localhost
set PG_PORT=5432
set PG_USER=postgres
set PG_PASSWORD=your_password_here
set PG_DATABASE_USER=user_db
set PG_DATABASE_ACCOUNT=account_db
set PG_DATABASE_TRANSACTION=transaction_db
set PG_DATABASE_PAYMENT=payment_db
set PG_DATABASE_NOTIFICATION=notification_db
```

**Linux/Mac:** Open `SIMPLE_RUN.sh` and change:
```bash
PG_HOST="localhost"
PG_PORT="5432"
PG_USER="postgres"
PG_PASSWORD="your_password_here"
PG_DATABASE_USER="user_db"
PG_DATABASE_ACCOUNT="account_db"
PG_DATABASE_TRANSACTION="transaction_db"
PG_DATABASE_PAYMENT="payment_db"
PG_DATABASE_NOTIFICATION="notification_db"
```

### 3. Run

**Windows:** Double-click `SIMPLE_RUN.bat`  
**Linux/Mac:**
```bash
chmod +x SIMPLE_RUN.sh
./SIMPLE_RUN.sh
```

---

## What Gets Generated

| Database | Tables | Records | Data Source |
|----------|--------|---------|-------------|
| `user_db` | users, roles, user_roles | 1,000 users | Local |
| `account_db` | accounts, account_types | ~2,500 accounts | Queries `user_db.users` via FDW |
| `transaction_db` | transactions, sagas, saga_steps | ~50K transactions | Queries `account_db.accounts` via FDW |
| `payment_db` | payment_orders, webhooks | ~2K payments | Queries `account_db.accounts` + `transaction_db.transactions` via FDW |
| `notification_db` | notification_audits | 5,000 notifications | Local |

### Transaction Patterns
- **Normal**: Salary deposits, expenses, savings, transfers
- **Fraud** (~5%): High-value, velocity, unusual hours, account takeover

---

## Verify

Run in each database:
```sql
SELECT * FROM get_data_summary();
```

Expected output:
```
 user_db:         users=1000, roles=3, user_roles=1000
 account_db:      accounts~2500, account_types=5
 transaction_db:  transactions~50000, sagas~50000, steps~200000
 payment_db:      payment_orders~2000, webhooks=50, deliveries~1500
 notification_db: notification_audits=5000
```

---

## Troubleshooting

| Error | Fix |
|-------|-----|
| `psql: not found` | Add PostgreSQL `bin` to PATH |
| `password authentication failed` | Check `PG_PASSWORD` in script |
| `database "user_db" does not exist` | Run CREATE DATABASE statements first |
| `foreign table "fdw_users" does not exist` | FDW setup failed - check host/port/password |
| `could not connect to server` | Verify `PG_HOST` and `PG_PORT`; check pg_hba.conf allows connections |
| `extension "postgres_fdw" does not exist` | Install postgres_fdw: `CREATE EXTENSION postgres_fdw;` in each DB |

---

## Re-run (Clean Slate)

To regenerate from scratch:
```sql
-- Run in each database:
TRUNCATE users, user_roles, roles, accounts, account_types, transactions, sagas, saga_step_executions, processed_transactions, payment_orders, webhook_subscriptions, webhook_deliveries, notification_audits CASCADE;

-- Drop FDW objects (optional, recreated automatically):
DROP FOREIGN TABLE IF EXISTS fdw_users, fdw_accounts, fdw_transactions;
DROP SERVER IF EXISTS user_server, account_server, transaction_server CASCADE;
```

Then run the script again.