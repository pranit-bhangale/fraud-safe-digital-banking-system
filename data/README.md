# Fraud-Safe Banking - Dummy Data Generator (FDW Version)

Generates realistic, set-based test data for **1,000 users** across all **5 PostgreSQL databases** using
**postgres_fdw** with full `user_id` tracking across every table.

## Files

| File             | Purpose                                                       |
|------------------|---------------------------------------------------------------|
| `dummy_data.sql` | Bulk set-based stored procedures + FDW setup across all 5 DBs |
| `data.bat`       | **Windows** one-click runner                                  |
| `data.sh`        | **Linux/Mac** one-click runner                                |

---

## How It Works

```
user_db          account_db                 transaction_db       payment_db              notification_db
┌─────────┐      ┌──────────────────────┐   ┌───────────────┐    ┌──────────────────┐    ┌──────────────────┐
│ users   │◄─────│ fdw_users            │   │               │    │                  │───►│ fdw_users        │
│ roles   │  FDW │ accounts             │◄──│ fdw_accounts  │◄───│ fdw_accounts     │    │ notification_    │
│user_roles      │ processed_txns       │◄──│ transactions  │◄───│ fdw_transactions │    │   audits         │
└─────────┘      └──────────────────────┘   └───────────────┘    └──────────────────┘    └──────────────────┘
```

All `user_id` columns (`users.id`, `accounts.user_id`, `processed_transactions.user_id`, `transactions.user_id`,
`payment_orders.user_id`, `webhook_subscriptions.user_id`, `notification_audits.user_id`) stay relationally consistent
via FDW.

---

## Quick Start

### 1. Ensure All 5 Databases Have Flyway `V1__init.sql` Applied

Start the services once (or run Flyway) against:
`user_db`, `account_db`, `transaction_db`, `payment_db`, `notification_db`.

### 2. Edit Credentials in `data.bat` or `data.sh`

Update `PG_HOST`, `PG_PORT`, `PG_USER`, `PG_PASSWORD`, and the 5 database names if needed.

### 3. Run

**Windows:** Double-click `data.bat`  
**Linux/Mac:**

```bash
chmod +x data.sh
./data.sh
```

---

## What Gets Generated (Set-Based Bulk Inserts)

| Database          | Tables                                                          | Approx. Volume                              | `user_id` Source                                        |
|-------------------|-----------------------------------------------------------------|---------------------------------------------|---------------------------------------------------------|
| `user_db`         | `users`, `roles`, `user_roles`                                  | 1,000 users, 3 roles                        | Generated (`Password123!`)                              |
| `account_db`      | `account_types`, `accounts`, `processed_transactions`           | ~2,000 accounts, ~45K+ processed txns       | `user_db.users` & `transaction_db.transactions` via FDW |
| `transaction_db`  | `transactions`, `sagas`, `saga_step_executions`                 | ~45K+ txns/sagas, ~180K+ steps              | `account_db.accounts` via FDW                           |
| `payment_db`      | `payment_orders`, `webhook_subscriptions`, `webhook_deliveries` | ~700 orders, 50 webhooks, ~1,000 deliveries | `account_db.accounts` via FDW                           |
| `notification_db` | `notification_audits`                                           | 5,000 notifications                         | `user_db.users` via FDW                                 |

---

## Verify

Run in each database:

```sql
SELECT * FROM get_data_summary();
```

---

## Re-run (Clean Slate)

Run in each database:

```sql
-- user_db:
TRUNCATE user_roles, users, roles CASCADE;
-- account_db:
TRUNCATE processed_transactions, accounts, account_types CASCADE;
-- transaction_db:
TRUNCATE saga_step_executions, sagas, transactions CASCADE;
-- payment_db:
TRUNCATE webhook_deliveries, webhook_subscriptions, payment_orders CASCADE;
-- notification_db:
TRUNCATE notification_audits CASCADE;
```

Then run `data.bat` or `data.sh` again.
