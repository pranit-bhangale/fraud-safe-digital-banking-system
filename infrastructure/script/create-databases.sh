#!/usr/bin/env bash
set -euo pipefail

POSTGRES_USER="${POSTGRES_USER:-postgres}"
MAINTENANCE_DB="${MAINTENANCE_DB:-postgres}"
POSTGRES_MULTIPLE_DATABASES="${POSTGRES_MULTIPLE_DATABASES:-user_db,account_db,transaction_db,payment_db,notification_db}"
CONTAINER_NAME="${1:-}"   # Docker container name; empty = local psql
ASSUME_YES="${ASSUME_YES:-}"

# --- Pre-flight: make sure the needed CLI exists ---
if [ -n "$CONTAINER_NAME" ]; then
  command -v docker >/dev/null 2>&1 || { echo "Error: docker not found in PATH."; exit 1; }
else
  command -v psql >/dev/null 2>&1 || {
    echo "Error: psql not found in PATH. Pass a Docker container name as \$1 or add PostgreSQL's bin folder to PATH."
    exit 1
  }
fi

# Reads SQL from stdin; extra args are passed to psql (e.g. -tA)
run_psql() {
  if [ -n "$CONTAINER_NAME" ]; then
    docker exec -i "$CONTAINER_NAME" psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$MAINTENANCE_DB" "$@"
  else
    psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$MAINTENANCE_DB" "$@"
  fi
}

# --- Parse and validate names ---
IFS=',' read -ra RAW_DBS <<< "$POSTGRES_MULTIPLE_DATABASES"
DBS=()
for name in "${RAW_DBS[@]}"; do
  name="$(echo "$name" | xargs)"            # trim whitespace
  [ -z "$name" ] && continue                # skip empty entries
  if [[ ! "$name" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
    echo "Error: invalid database name '$name'"; exit 1
  fi
  if [ "$name" = "$MAINTENANCE_DB" ]; then
    echo "Error: refusing to drop maintenance database '$MAINTENANCE_DB'"; exit 1
  fi
  DBS+=("$name")
done

if [ "${#DBS[@]}" -eq 0 ]; then
  echo "Error: no database names provided."; exit 1
fi

# --- One query to find which databases already exist ---
EXISTING="$(echo "SELECT datname FROM pg_database;" | run_psql -tA | tr -d '\r')"

# --- Build the plan ---
SQL=""
TO_DROP=()
TO_CREATE=()
for db in "${DBS[@]}"; do
  if grep -qx "$db" <<< "$EXISTING"; then
    TO_DROP+=("$db")
    SQL+="DROP DATABASE \"$db\" WITH (FORCE);"$'\n'
  else
    TO_CREATE+=("$db")
  fi
  SQL+="CREATE DATABASE \"$db\";"$'\n'
done

echo "Plan:"
[ "${#TO_DROP[@]}"   -gt 0 ] && echo "  Drop + recreate (exists): ${TO_DROP[*]}"
[ "${#TO_CREATE[@]}" -gt 0 ] && echo "  Create (new):             ${TO_CREATE[*]}"

# --- Confirm only if something will actually be dropped ---
if [ "${#TO_DROP[@]}" -gt 0 ] && [ -z "$ASSUME_YES" ]; then
  read -r -p "Existing databases will lose all data. Type 'yes' to continue: " answer
  [ "$answer" = "yes" ] || { echo "Aborted."; exit 1; }
fi

# --- Execute everything in a single psql session ---
printf '%s' "$SQL" | run_psql

echo "All databases ready: ${DBS[*]}"