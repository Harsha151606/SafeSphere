#!/usr/bin/env bash
# Development only. Starts its own MySQL instance, never contacts a system database.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
root="$PWD"
base="${MYSQL_HOME:-/usr/local/mysql}"
port="${SAFE_MYSQL_PORT:-33460}"
[[ "$port" =~ ^[0-9]+$ ]] || exit 2
if [[ -x /usr/libexec/java_home ]]; then export JAVA_HOME="$(/usr/libexec/java_home -v 17)"; fi
[[ -x "$base/bin/mysqld" ]] || { echo 'Set MYSQL_HOME to your local MySQL 8 installation.' >&2; exit 1; }
export PATH="$base/bin:$JAVA_HOME/bin:$PATH"
(cd backend && ./gradlew bootJar)
dir="$root/.local"
mkdir -p "$dir"
chmod 700 "$dir"
socket="$dir/db.sock"
[[ ${#socket} -lt 103 ]] || { echo 'Project path too long for a MySQL socket. Use a shorter path.' >&2; exit 1; }
if [[ -e "$dir/mysql.pid" ]] && kill -0 "$(cat "$dir/mysql.pid")" 2>/dev/null; then
    echo 'SafeSphere development MySQL is already running.' >&2; exit 1
fi
args=(--no-defaults --basedir="$base" --datadir="$dir/mysql" --log-error="$dir/mysql.log")
if [[ ! -d "$dir/mysql" ]]; then
    openssl rand -hex 32 > "$dir/password"
    openssl rand -hex 32 > "$dir/admin"
    mysqld "${args[@]}" --initialize-insecure
    cat > "$dir/first-start.sql" <<SQL
ALTER USER 'root'@'localhost' IDENTIFIED BY '$(cat "$dir/admin")';
CREATE DATABASE IF NOT EXISTS safesphere CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'safesphere'@'127.0.0.1' IDENTIFIED BY '$(cat "$dir/password")';
GRANT ALL ON safesphere.* TO 'safesphere'@'127.0.0.1';
SQL
fi
export DB_PASSWORD="$(cat "$dir/password")" DB_USER=safesphere
[[ ! -e "$dir/first-start.sql" ]] || args+=(--init-file="$dir/first-start.sql")
mysqld "${args[@]}" --socket="$socket" --bind-address=127.0.0.1 --port="$port" --mysqlx=0 \
    --pid-file="$dir/mysql.pid" --skip-name-resolve --skip-log-bin --local-infile=0 &
db=$!
api=""
stop_local() {
    if [[ -n "$api" ]]; then kill -TERM "$api" 2>/dev/null || true; wait "$api" 2>/dev/null || true; fi
    kill -TERM "$db" 2>/dev/null || true
    wait "$db" 2>/dev/null || true
}
trap stop_local EXIT
trap 'exit 130' INT TERM
for i in {1..60}; do
    kill -0 "$db" 2>/dev/null || { echo "MySQL stopped. See $dir/mysql.log"; exit 1; }
    if MYSQL_PWD="$DB_PASSWORD" mysql --no-defaults -h127.0.0.1 -P"$port" -u"$DB_USER" safesphere -e 'SELECT 1' >/dev/null 2>&1; then break; fi
    sleep 1
done
MYSQL_PWD="$DB_PASSWORD" mysql --no-defaults -h127.0.0.1 -P"$port" -u"$DB_USER" safesphere -e 'SELECT 1' >/dev/null
if [[ -f "$dir/first-start.sql" ]]; then mv "$dir/first-start.sql" "$dir/initialized.sql"; fi
export DB_URL="jdbc:mysql://127.0.0.1:$port/safesphere?connectionTimeZone=UTC&sslMode=REQUIRED"
export BIND_ADDRESS=127.0.0.1 PORT="${PORT:-8080}"
export FIREBASE_PROJECT_ID=""
if [[ ! -s "$dir/jwt" ]]; then openssl rand -base64 48 > "$dir/jwt"; fi
export JWT_SECRET_BASE64="$(cat "$dir/jwt")"
export RELAY_KEY_DIR="$dir/relay-keys"
java -jar backend/build/libs/safesphere-api-1.0.0.jar &
api=$!
if [[ "${1:-}" == "--check" ]]; then
    for i in {1..45}; do
        kill -0 "$api" || exit 1
        if curl -fsS "http://127.0.0.1:$PORT/health" 2>/dev/null; then echo; exit 0; fi
        sleep 1
    done
    exit 1
fi
wait "$api"
