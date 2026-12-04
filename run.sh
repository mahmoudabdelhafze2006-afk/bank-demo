#!/usr/bin/env bash
# =============================================================================
#  bank-demo - one-command start on Linux / macOS
#
#  Two modes:
#    ./run.sh                 -> MySQL (asks for the password, imports the schema ONLY on first run)
#    ./run.sh --h2            -> no MySQL needed, embedded H2 file in ./data
#
#  Data is never reset: the MySQL schema is imported only when the `users` table is
#  missing, and the H2 sample rows are loaded only when the database file is missing.
# =============================================================================
set -u

MODE="mysql"
if [ "${1:-}" = "--h2" ] || [ "${1:-}" = "--local" ]; then MODE="h2"; fi

DB_NAME="${DB_NAME:-bank_system}"
DB_USER="${DB_USERNAME:-root}"
DB_PASS="${DB_PASSWORD:-}"
PORT="${PORT:-8080}"
DB_PATH="${DB_PATH:-./data/bank_system}"
JAR="backend/target/bank-demo-1.0.0.jar"

cd "$(dirname "$0")" || exit 1

say()  { printf "\033[1;36m==> %s\033[0m\n" "$*"; }
warn() { printf "\033[1;33m[!] %s\033[0m\n" "$*"; }
die()  { printf "\033[1;31m[x] %s\033[0m\n" "$*"; exit 1; }

# ---------- build if needed ----------
if [ ! -f "$JAR" ]; then
  say "First run: building the backend (this downloads Maven dependencies once)"
  command -v mvn >/dev/null 2>&1 || die "Maven is required to build: https://maven.apache.org/download.cgi"
  mvn -B -q -f backend/pom.xml -DskipTests package || die "The build failed - see the Maven output above."
fi

# =============================== H2 mode =====================================
if [ "$MODE" = "h2" ]; then
  H2_JAR="$(find "$HOME/.m2" -name 'h2-*.jar' 2>/dev/null | head -1)"
  [ -n "$H2_JAR" ] || die "H2 driver not found in ~/.m2 - run the build first."
  bash tests/db/create-h2-db.sh "$H2_JAR" "$DB_PATH" "$(pwd)"
  say "Starting on http://localhost:$PORT  (embedded H2, data in ${DB_PATH}.mv.db, Ctrl+C stops)"
  printf "    users: customer1 / teller1 / manager1 / admin1 / auditor1 - password Demo@1234\n\n"
  exec java -jar "$JAR" --spring.profiles.active=local --server.port="$PORT"
fi

# ============================== MySQL mode ===================================
say "Checking Java, Maven and the MySQL client"
command -v java >/dev/null 2>&1 || die "Java is not installed. Install JDK 17: sudo apt install openjdk-17-jdk"
JAVA_MAJOR="$(java -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+).*/\1/')"
[ "${JAVA_MAJOR:-0}" -ge 17 ] 2>/dev/null || warn "Java $JAVA_MAJOR detected; 17 or newer is recommended"

MYSQL_BIN=""
for c in mysql mariadb; do command -v "$c" >/dev/null 2>&1 && MYSQL_BIN="$c" && break; done
[ -n "$MYSQL_BIN" ] || die "The MySQL client is not installed: sudo apt install mysql-client"

# ---------- make sure the server is running ----------
if ! "$MYSQL_BIN" -h 127.0.0.1 -u "$DB_USER" ${DB_PASS:+-p"$DB_PASS"} -e "SELECT 1" >/dev/null 2>&1; then
  say "Trying to start the database service..."
  (sudo service mysql start 2>/dev/null || sudo service mariadb start 2>/dev/null || brew services start mysql 2>/dev/null) >/dev/null 2>&1
  sleep 3
fi

if [ -z "$DB_PASS" ]; then
  printf "MySQL password for user '%s' (press Enter if there is none): " "$DB_USER"
  read -r -s DB_PASS; echo
fi

if ! "$MYSQL_BIN" -h 127.0.0.1 -u "$DB_USER" ${DB_PASS:+-p"$DB_PASS"} -e "SELECT 1" >/dev/null 2>&1; then
  die "Cannot connect to MySQL. Is the service running? Is the password right?"
fi
say "MySQL connection OK"

# ---------- import ONLY when the database does not exist yet ----------
HAS_DB="$("$MYSQL_BIN" -h 127.0.0.1 -u "$DB_USER" ${DB_PASS:+-p"$DB_PASS"} -N -B -e \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${DB_NAME}' AND table_name='users';" 2>/dev/null)"
if [ "${HAS_DB:-0}" -eq 0 ]; then
  say "Importing the schema and the sample data (first run only)"
  sed 's/\r$//' database/mysql/bank_system_sample.sql | "$MYSQL_BIN" -h 127.0.0.1 -u "$DB_USER" ${DB_PASS:+-p"$DB_PASS"}
  sed 's/\r$//' database/mysql/demo-passwords.sql     | "$MYSQL_BIN" -h 127.0.0.1 -u "$DB_USER" ${DB_PASS:+-p"$DB_PASS"}
  say "Sample data ready - the password for all five users is Demo@1234"
else
  say "Database '$DB_NAME' already exists - your data is left untouched"
fi

# ---------- start ----------
export DB_URL="jdbc:mysql://127.0.0.1:3306/${DB_NAME}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
export DB_USERNAME="$DB_USER"
export DB_PASSWORD="$DB_PASS"
export PORT

say "Starting on http://localhost:$PORT  (MySQL, Ctrl+C stops)"
printf "    users: customer1 / teller1 / manager1 / admin1 / auditor1 - password Demo@1234\n\n"
exec java -jar "$JAR" --server.port="$PORT"
