#!/usr/bin/env bash
# =============================================================================
#  Creates a brand-new H2 database (schema + sample data) for the fallback
#  file profile. Does NOTHING if the database file already exists, so it can be
#  called on every start without ever resetting balances.
#
#  Usage:
#     tests/db/create-h2-db.sh <h2-jar> <database-file-base> [repo-root]
#  Example:
#     tests/db/create-h2-db.sh ~/.m2/repository/com/h2database/h2/2.1.214/h2-2.1.214.jar ./data/bank_system
# =============================================================================
set -euo pipefail

H2_JAR="${1:?usage: create-h2-db.sh <h2-jar> <database-file-base> [repo-root]}"
DB_BASE="${2:?usage: create-h2-db.sh <h2-jar> <database-file-base> [repo-root]}"
ROOT="${3:-$(cd "$(dirname "$0")/../.." && pwd)}"

JDBC="jdbc:h2:file:${DB_BASE};MODE=LEGACY;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE"

if [ -f "${DB_BASE}.mv.db" ]; then
  echo "[db] ${DB_BASE}.mv.db already exists - leaving it untouched (this is what keeps your balances)"
  exit 0
fi

mkdir -p "$(dirname "$DB_BASE")"
echo "[db] creating a new H2 database at ${DB_BASE}.mv.db"
java -cp "$H2_JAR" org.h2.tools.RunScript -url "$JDBC" -user sa -script "$ROOT/database/h2/bank_system_h2_schema.sql"
java -cp "$H2_JAR" org.h2.tools.RunScript -url "$JDBC" -user sa -script "$ROOT/database/h2/bank_system_h2_seed.sql"
echo "[db] schema + sample data loaded once. Password for the 5 sample users: Demo@1234"
