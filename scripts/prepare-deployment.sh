#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
mkdir -p .local/deploy
for name in db_password mysql_root jwt_key; do
    path=".local/deploy/$name"
    if [[ ! -s "$path" ]]; then openssl rand -base64 48 | tr -d '\n' > "$path"; fi
done
(cd backend && ./gradlew bootJar)
docker compose config --quiet
