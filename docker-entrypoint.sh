#!/bin/sh
# =============================================================================
#  Container entrypoint.
#
#  DATA PERSISTENCE: the H2 database lives at $DB_PATH (default /app/data/...).
#  The sample rows are loaded ONLY when the database file does not exist yet,
#  so a restart of the container never resets balances. The schema itself is
#  applied by Spring Boot on every start (CREATE TABLE IF NOT EXISTS only).
#
#  !!! Mount a volume at /app/data (or point DB_PATH at one) or the container
#  filesystem - and the database - is thrown away on every redeploy.
# =============================================================================
set -eu

DB_BASE="${DB_PATH:-/app/data/bank_system}"
H2_JAR="$(find /opt/h2 -name 'h2-*.jar' | head -1)"

if [ ! -f "${DB_BASE}.mv.db" ]; then
  echo "[entrypoint] no database at ${DB_BASE}.mv.db - creating it and loading the sample data once"
  mkdir -p "$(dirname "$DB_BASE")"
  java -cp "$H2_JAR" org.h2.tools.RunScript \
    -url "jdbc:h2:file:${DB_BASE};MODE=LEGACY;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE" \
    -user sa -script /app/seed.sql
else
  echo "[entrypoint] existing database found at ${DB_BASE}.mv.db - keeping all data"
fi

exec java $JAVA_OPTS -jar /app/bank-demo.jar
