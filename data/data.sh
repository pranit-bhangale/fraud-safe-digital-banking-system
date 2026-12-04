#!/bin/bash
set -uo pipefail
cd "$(dirname "$0")"
export MSYS_NO_PATHCONV=1      # Git-Bash on Windows: stop it rewriting /paths passed to docker

# ============================================================
# EDIT THESE (or override from the environment, e.g. PG_MODE=docker ./run_data_generator.sh)
# ============================================================
PG_MODE="${PG_MODE:-auto}"                 # auto | local | docker
PG_USER="${PG_USER:-postgres}"
PG_PASSWORD="${PG_PASSWORD:-postgres}"

# --- local mode: psql/pg_dump run on THIS machine and connect over TCP
PG_HOST="${PG_HOST:-localhost}"
PG_PORT="${PG_PORT:-5432}"

# --- docker mode: psql/pg_dump run INSIDE the container(s) via `docker exec`
# One container hosting all 5 DBs is the default. For one container per DB, set each name.
DOCKER_CONTAINER="${DOCKER_CONTAINER:-postgres}"
DOCKER_CONTAINER_USER="${DOCKER_CONTAINER_USER:-$DOCKER_CONTAINER}"
DOCKER_CONTAINER_ACCOUNT="${DOCKER_CONTAINER_ACCOUNT:-$DOCKER_CONTAINER}"
DOCKER_CONTAINER_TRANSACTION="${DOCKER_CONTAINER_TRANSACTION:-$DOCKER_CONTAINER}"
DOCKER_CONTAINER_PAYMENT="${DOCKER_CONTAINER_PAYMENT:-$DOCKER_CONTAINER}"
DOCKER_CONTAINER_NOTIFICATION="${DOCKER_CONTAINER_NOTIFICATION:-$DOCKER_CONTAINER}"
DOCKER_INTERNAL_PORT="${DOCKER_INTERNAL_PORT:-5432}"   # port Postgres listens on INSIDE the container

# --- FDW address override. postgres_fdw connects FROM the DB server, so this must be an
#     address the server itself can reach. Leave empty to auto-pick (see fdw_host/fdw_port).
#     Needed e.g. when local mode talks to a container published on a non-5432 host port:
#     FDW_HOST=localhost FDW_PORT=5432
FDW_HOST="${FDW_HOST:-}"
FDW_PORT="${FDW_PORT:-}"

PG_DATABASE_USER="${PG_DATABASE_USER:-user_db}"
PG_DATABASE_ACCOUNT="${PG_DATABASE_ACCOUNT:-account_db}"
PG_DATABASE_TRANSACTION="${PG_DATABASE_TRANSACTION:-transaction_db}"
PG_DATABASE_PAYMENT="${PG_DATABASE_PAYMENT:-payment_db}"
PG_DATABASE_NOTIFICATION="${PG_DATABASE_NOTIFICATION:-notification_db}"

USER_COUNT="${USER_COUNT:-1000}"
NOTIFICATION_COUNT="${NOTIFICATION_COUNT:-5000}"

# Rollback safety net: data-only dump of every DB taken before the clean. On failure the DBs are
# restored to exactly what they held before. 0 = skip the dump (rollback then leaves DBs empty).
BACKUP_BEFORE_CLEAN="${BACKUP_BEFORE_CLEAN:-1}"
KEEP_BACKUP="${KEEP_BACKUP:-0}"            # 1 = keep the dump even after a successful run
# ============================================================

export PGPASSWORD="$PG_PASSWORD"
QUIET_OPTS="-c client_min_messages=warning"
NOTICE_OPTS="-c client_min_messages=notice"
export PGOPTIONS="$QUIET_OPTS"

ROLES=(user account transaction payment notification)
PROTECTED_TABLES=(flyway_schema_history databasechangelog databasechangeloglock schema_migrations __EFMigrationsHistory)

db_name() {
    case "$1" in
        user) echo "$PG_DATABASE_USER";; account) echo "$PG_DATABASE_ACCOUNT";;
        transaction) echo "$PG_DATABASE_TRANSACTION";; payment) echo "$PG_DATABASE_PAYMENT";;
        notification) echo "$PG_DATABASE_NOTIFICATION";;
    esac
}
db_container() {
    case "$1" in
        user) echo "$DOCKER_CONTAINER_USER";; account) echo "$DOCKER_CONTAINER_ACCOUNT";;
        transaction) echo "$DOCKER_CONTAINER_TRANSACTION";; payment) echo "$DOCKER_CONTAINER_PAYMENT";;
        notification) echo "$DOCKER_CONTAINER_NOTIFICATION";;
    esac
}

# Address of <to-role>'s DB as seen from <from-role>'s Postgres SERVER (used by postgres_fdw)
fdw_host() {
    if [ -n "$FDW_HOST" ]; then echo "$FDW_HOST"; return; fi
    if [ "$PG_MODE" = "docker" ]; then
        if [ "$(db_container "$1")" = "$(db_container "$2")" ]; then echo "localhost"; else db_container "$2"; fi
    else
        echo "$PG_HOST"
    fi
}
fdw_port() {
    if [ -n "$FDW_PORT" ]; then echo "$FDW_PORT"; return; fi
    if [ "$PG_MODE" = "docker" ]; then echo "$DOCKER_INTERNAL_PORT"; else echo "$PG_PORT"; fi
}

# ------------------------------------------------------------
# One connection abstraction: everything below works identically in local and docker mode.
# SQL/files are always fed through stdin, so nothing has to be copied into a container.
# ------------------------------------------------------------
psql_db() {   # psql_db <role> [psql args...]
    local role="$1"; shift
    local db; db="$(db_name "$role")"
    if [ "$PG_MODE" = "docker" ]; then
        docker exec -i -e PGPASSWORD -e PGOPTIONS "$(db_container "$role")" \
            psql -X -q -U "$PG_USER" -d "$db" -v ON_ERROR_STOP=1 \
                 -v "pguser=$PG_USER" -v "pgpw=$PG_PASSWORD" "$@"
    else
        psql -X -q -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$db" -v ON_ERROR_STOP=1 \
             -v "pguser=$PG_USER" -v "pgpw=$PG_PASSWORD" "$@"
    fi
}
pgdump_db() { # pgdump_db <role> [pg_dump args...]  -> stdout
    local role="$1"; shift
    local db; db="$(db_name "$role")"
    if [ "$PG_MODE" = "docker" ]; then
        docker exec -e PGPASSWORD "$(db_container "$role")" pg_dump -U "$PG_USER" -d "$db" "$@"
    else
        pg_dump -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$db" "$@"
    fi
}
run_file() { psql_db "$1" -f - < "$2" || exit 1; }                       # run_file <role> <file>
run_sql()  { printf '%s\n' "$2" | psql_db "$1" -f - || exit 1; }          # run_sql  <role> "<sql>"

# ------------------------------------------------------------
# Failure handling
# ------------------------------------------------------------
SUCCESS=0
CLEAN_ARMED=0          # becomes 1 right before we first modify data
BACKUP_DIR=""
STEP=0
TOTAL=16

step() { STEP=$((STEP + 1)); echo "[$STEP/$TOTAL] $*"; }
die()  { echo "ERROR: $*"; exit 1; }

# Cross-database work cannot be one transaction. Each psql call is atomic on its own (single
# statement/CALL), and ANY later failure triggers this: wipe the generated data everywhere, then
# restore the pre-run backup (if one was taken) so every DB returns to its original state.
cleanup_on_exit() {
    local rc=$?
    trap - EXIT INT TERM
    if [ "$SUCCESS" -eq 1 ]; then
        if [ -n "$BACKUP_DIR" ] && [ "$KEEP_BACKUP" != "1" ]; then rm -rf "$BACKUP_DIR"; fi
        return
    fi
    echo ""
    echo "============================================================"
    echo "  FAILED (exit code $rc) - see the error above."
    if [ "$CLEAN_ARMED" -eq 1 ]; then
        echo "  Rolling back all databases..."
        local role db failed=0
        for role in "${ROLES[@]}"; do
            db="$(db_name "$role")"
            if [ -s "$BACKUP_DIR/$role.sql" ]; then
                if printf 'CALL clean_all_data(true);\n' | psql_db "$role" -f - >/dev/null 2>&1 \
                   && psql_db "$role" -1 -f - < "$BACKUP_DIR/$role.sql" >/dev/null 2>&1; then
                    echo "       restored $db to its pre-run state"
                else
                    echo "       COULD NOT restore $db  (backup kept: $BACKUP_DIR/$role.sql)"; failed=1
                fi
            else
                if printf 'CALL clean_all_data(false);\n' | psql_db "$role" -f - >/dev/null 2>&1; then
                    echo "       cleaned  $db"
                else
                    echo "       COULD NOT clean $db"; failed=1
                fi
            fi
        done
        if [ "$failed" -eq 0 ] && [ -n "$BACKUP_DIR" ]; then rm -rf "$BACKUP_DIR"; fi
        [ "$failed" -eq 1 ] && echo "  Rollback incomplete - fix the cause and re-run (a re-run starts with a full clean)."
    fi
    echo "============================================================"
    exit "$rc"
}
trap cleanup_on_exit EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------
# Preflight
# ------------------------------------------------------------
echo ""
echo "============================================================"
echo "  FRAUD-SAFE BANKING - ONE-CLICK DATA GENERATOR (FDW)"
echo "============================================================"
echo ""

[ -f dummy_data.sql ] || die "dummy_data.sql not found in $(pwd)"

if [ "$PG_MODE" = "auto" ]; then
    if command -v psql >/dev/null 2>&1 \
       && PGCONNECT_TIMEOUT=3 psql -X -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$PG_DATABASE_USER" -tAc "SELECT 1" >/dev/null 2>&1; then
        PG_MODE="local"
    elif command -v docker >/dev/null 2>&1 \
         && [ "$(docker inspect -f '{{.State.Running}}' "$DOCKER_CONTAINER_USER" 2>/dev/null)" = "true" ]; then
        PG_MODE="docker"
    else
        die "auto-detect failed: no reachable local Postgres at $PG_HOST:$PG_PORT and no running container named '$DOCKER_CONTAINER_USER'. Set PG_MODE / DOCKER_CONTAINER."
    fi
fi
case "$PG_MODE" in
    local)
        command -v psql >/dev/null 2>&1 || die "psql not found in PATH (or use PG_MODE=docker)"
        if [ "$BACKUP_BEFORE_CLEAN" = "1" ]; then
            command -v pg_dump >/dev/null 2>&1 || die "pg_dump not found in PATH (install it or set BACKUP_BEFORE_CLEAN=0)"
        fi
        echo "  Mode: LOCAL  ($PG_HOST:$PG_PORT as $PG_USER)";;
    docker)
        command -v docker >/dev/null 2>&1 || die "docker not found in PATH"
        for role in "${ROLES[@]}"; do
            [ "$(docker inspect -f '{{.State.Running}}' "$(db_container "$role")" 2>/dev/null)" = "true" ] \
                || die "container '$(db_container "$role")' (for $(db_name "$role")) is not running"
        done
        echo "  Mode: DOCKER (psql runs inside the container(s); user $PG_USER)";;
    *) die "PG_MODE must be auto, local or docker";;
esac
echo ""

step "Checking database connections..."
for role in "${ROLES[@]}"; do
    if printf 'SELECT 1;\n' | psql_db "$role" -tA -f - >/dev/null 2>&1; then
        echo "       [ OK ] $(db_name "$role")"
    else
        die "cannot connect to $(db_name "$role") (does it exist? is the password correct?)"
    fi
done

step "Deploying dummy_data.sql (functions/procedures only - no data touched)..."
for role in "${ROLES[@]}"; do
    run_file "$role" dummy_data.sql
    echo "       deployed to $(db_name "$role")"
done

step "Analyzing table schemas in ALL databases (fail-fast, nothing modified yet)..."
for role in "${ROLES[@]}"; do
    PGOPTIONS="$NOTICE_OPTS" run_sql "$role" "CALL analyze_schema();" 2>&1 | grep -v '^$' | sed 's/^/       /'
    [ "${PIPESTATUS[0]}" -eq 0 ] || exit 1
done

# ------------------------------------------------------------
# Backup (this is what makes the rollback a true rollback)
# ------------------------------------------------------------
step "Backing up current data (rollback snapshot)..."
if [ "$BACKUP_BEFORE_CLEAN" = "1" ]; then
    BACKUP_DIR="$(pwd)/.backup_$(date +%Y%m%d_%H%M%S)"
    mkdir -p "$BACKUP_DIR" || die "cannot create $BACKUP_DIR"
    DUMP_ARGS=(--data-only --disable-triggers --no-owner)
    for t in "${PROTECTED_TABLES[@]}"; do DUMP_ARGS+=("--exclude-table-data=$t"); done
    for role in "${ROLES[@]}"; do
        pgdump_db "$role" "${DUMP_ARGS[@]}" > "$BACKUP_DIR/$role.sql" || die "pg_dump failed for $(db_name "$role")"
        echo "       saved $(db_name "$role")  ($(wc -c < "$BACKUP_DIR/$role.sql" | tr -d ' ') bytes)"
    done
else
    echo "       skipped (BACKUP_BEFORE_CLEAN=0) - a failure will leave the DBs empty, not restored"
fi

# ------------------------------------------------------------
# Clean -> FDW -> generate -> verify
# ------------------------------------------------------------
step "Cleaning existing data in ALL databases..."
CLEAN_ARMED=1
for role in "${ROLES[@]}"; do
    run_sql "$role" "CALL clean_all_data();"
    echo "       cleaned $(db_name "$role")"
done

step "Setting up FDW in $PG_DATABASE_ACCOUNT..."
run_sql account "CALL setup_fdw_account_db(
    '$(fdw_host account user)', $(fdw_port account user), '$PG_DATABASE_USER',
    '$(fdw_host account transaction)', $(fdw_port account transaction), '$PG_DATABASE_TRANSACTION',
    :'pguser', :'pgpw');"

step "Setting up FDW in $PG_DATABASE_TRANSACTION..."
run_sql transaction "CALL setup_fdw_transaction_db(
    '$(fdw_host transaction account)', $(fdw_port transaction account), '$PG_DATABASE_ACCOUNT',
    :'pguser', :'pgpw');"

step "Setting up FDW in $PG_DATABASE_PAYMENT..."
run_sql payment "CALL setup_fdw_payment_db(
    '$(fdw_host payment account)', $(fdw_port payment account), '$PG_DATABASE_ACCOUNT',
    '$(fdw_host payment transaction)', $(fdw_port payment transaction), '$PG_DATABASE_TRANSACTION',
    :'pguser', :'pgpw');"

step "Setting up FDW in $PG_DATABASE_NOTIFICATION..."
run_sql notification "CALL setup_fdw_notification_db(
    '$(fdw_host notification user)', $(fdw_port notification user), '$PG_DATABASE_USER',
    :'pguser', :'pgpw');"

step "Generating $USER_COUNT users in $PG_DATABASE_USER..."
run_sql user "CALL generate_all_users($USER_COUNT);"

step "Generating accounts in $PG_DATABASE_ACCOUNT..."
run_sql account "CALL generate_all_accounts();"

step "Generating transactions, sagas, and saga steps in $PG_DATABASE_TRANSACTION..."
run_sql transaction "CALL generate_all_transactions();"

step "Generating processed transactions in $PG_DATABASE_ACCOUNT..."
run_sql account "CALL generate_processed_transactions();"

step "Generating payments and webhooks in $PG_DATABASE_PAYMENT..."
run_sql payment "CALL generate_payment_orders();"

step "Generating notifications in $PG_DATABASE_NOTIFICATION..."
run_sql notification "CALL generate_notification_audits($NOTIFICATION_COUNT);"

step "Verifying cross-database integrity (any failure rolls everything back)..."
for role in "${ROLES[@]}"; do
    PGOPTIONS="$NOTICE_OPTS" run_sql "$role" "CALL verify_integrity();" 2>&1 | grep -v '^$' | sed 's/^/       /'
    [ "${PIPESTATUS[0]}" -eq 0 ] || exit 1
done

SUCCESS=1

echo ""
echo "============================================================"
echo "  ROW COUNTS"
echo "============================================================"
for role in "${ROLES[@]}"; do
    echo ""
    echo "--- $(db_name "$role") ---"
    run_sql "$role" "SELECT * FROM get_data_summary();"
done

echo ""
echo "DONE"