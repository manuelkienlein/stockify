#!/bin/sh
# Exercise a fresh, isolated installation without source trees or development ports.
set -eu
unset COMPOSE_FILE COMPOSE_PROFILES MARKET_DATA_CONFIG_FILE MARKET_DATA_INIT_DIR
unset MARKET_DATA_DB_PASSWORD MARKET_DATA_API_KEY MARKET_DATA_ADMIN_KEY
root=$PWD
tmp=$(mktemp -d)
cp compose.yaml "$tmp/"
cd "$tmp"
export STOCKIFY_REGISTRY=local STOCKIFY_VERSION=ci STOCKIFY_WEB_PORT=13000
export STOCKIFY_DB_PASSWORD=$(openssl rand -hex 24)
export STOCKIFY_MARKET_SYNC_CRON=off
export COMPOSE_PROJECT_NAME="stockify-install-$(openssl rand -hex 8)"
stack() { docker compose -f compose.yaml "$@"; }
cleanup() {
  if [ "$?" -ne 0 ]; then stack --profile market-data logs; fi
  stack --profile market-data down -v
  if [ -d market-data ]; then
    rm -f market-data/config.yaml market-data/init/instruments.csv market-data/init/currencies.csv
    rmdir market-data/init
    rmdir market-data
  fi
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

# Enable the optional profile with the configuration and seed files beside Compose.
mkdir -p market-data/init
cp "$root/market-data/internal/config/testdata/config.yaml" market-data/config.yaml
cp "$root/market-data/init/instruments.csv" "$root/market-data/init/currencies.csv" market-data/init/
export MARKET_DATA_DB_PASSWORD=$(openssl rand -hex 24)
export MARKET_DATA_API_KEY=$(openssl rand -hex 32)
export MARKET_DATA_ADMIN_KEY=$(openssl rand -hex 32)
export MARKET_DATA_PORT=18081
stack --profile market-data config --format json | jq -e '
  all(.services[]; has("build") | not) and
  .services["market-data"].image == "local/stockify-market-data:ci"'
docker run --rm --network none local/stockify-market-data:ci validate-config
stack --profile market-data up --no-build --pull never --wait --wait-timeout 180 market-data
sh "$root/tests/integration/check-market-data.sh"
curl -fsS "$base/backend/q/health/ready" | jq -e '.status == "UP"'
