#!/bin/sh
# Use a unique Compose project and test-only database. No real API keys required.
set -eu
cd "$(dirname "$0")/.."
project="mdtest-$(openssl rand -hex 6)"
export MARKET_DATA_API_KEY="$(openssl rand -hex 24)"
export POSTGRES_PASSWORD="$(openssl rand -hex 24)"
export MARKET_DATA_INIT_DIR=./init MARKET_DATA_ADMIN_KEY="$(openssl rand -hex 24)"
export MARKET_DATA_PORT=0 EODHD_API_TOKEN='' AWS_ACCESS_KEY_ID='' AWS_SECRET_ACCESS_KEY='' AWS_SESSION_TOKEN=''
compose_test() {
  docker compose -p "$project" --env-file /dev/null -f compose.yaml -f compose.test.yaml "$@"
}
compose_test config --quiet
if [ "${1:-}" = "--check" ]; then exit 0; fi
docker info >/dev/null
cleanup() {
  compose_test down -v --remove-orphans --rmi local
}
trap cleanup EXIT
compose_test up -d --wait --build db market-data
compose_test run --build --rm tests
compose_test exec -T market-data sh -ec '
  wget -qO- http://127.0.0.1:8080/health/ready
  market-data sync --only catalog
  wget -qO /tmp/sample.zip --header="Authorization: Bearer $MARKET_DATA_API_KEY" http://127.0.0.1:8080/api/v1/exports/market-data.zip
  unzip -l /tmp/sample.zip | grep -q stockify-data/currencies.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/fx_rates.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/instruments.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/organizations.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/reports.csv
  market-data export --output /tmp/cli.zip
  cmp /tmp/sample.zip /tmp/cli.zip
'
