#!/bin/sh
# Exercise a fresh, isolated installation without source trees or development ports.
set -eu
unset COMPOSE_FILE COMPOSE_PROJECT_NAME
tmp=$(mktemp -d)
cp compose.yaml "$tmp/"
cd "$tmp"
export STOCKIFY_REGISTRY=local STOCKIFY_VERSION=ci STOCKIFY_WEB_PORT=13000
export STOCKIFY_DB_PASSWORD=$(openssl rand -hex 24)
export STOCKIFY_MARKET_SYNC_CRON=off
project="stockify-install-$(openssl rand -hex 8)"
stack() { docker compose -p "$project" -f compose.yaml "$@"; }
cleanup() {
  if [ "$?" -ne 0 ]; then stack logs; fi
  stack down -v
  rm compose.yaml
  rmdir "$tmp"
}
trap cleanup EXIT
stack config --format json | jq -e '
  (.services | keys) == ["core", "db", "web"] and
  all(.services[]; has("build") | not) and
  (.services.core.ports == null and .services.db.ports == null)'
stack up --no-build --pull never --wait --wait-timeout 180
base="http://127.0.0.1:$STOCKIFY_WEB_PORT"
html=$(curl -fsS "$base/")
echo "$html" | grep -q 'id="__nuxt"'
curl -fsS "$base/backend/q/health/ready" | jq -e '.status == "UP"'
curl -fsS "$base/backend/api/v1/registrations" -H 'X-Stockify-Request: 1' \
  -H 'Content-Type: application/json' \
  -d '{"email":"owner@example.test","password":"temporary-test-only"}' | jq -e '.role == "ADMIN"'
