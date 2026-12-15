#!/bin/sh
# Use a unique Compose project and test-only database. No real API keys required.
set -eu
cd "$(dirname "$0")/.."
project="mdtest-$(openssl rand -hex 6)"
export MARKET_DATA_API_KEY="$(openssl rand -hex 24)"
export POSTGRES_PASSWORD="$(openssl rand -hex 24)"
export MARKET_DATA_INIT_DIR=./init MARKET_DATA_ADMIN_KEY="$(openssl rand -hex 24)"
export MARKET_DATA_PORT=0 EODHD_API_TOKEN='' SEC_CONTACT='' AWS_ACCESS_KEY_ID='' AWS_SECRET_ACCESS_KEY='' AWS_SESSION_TOKEN=''
compose_test() {
  docker compose -p "$project" --env-file /dev/null -f compose.yaml -f compose.test.yaml "$@"
}
compose_test config --quiet
if [ "${1:-}" = "--check" ]; then exit 0; fi
docker info >/dev/null
cleanup() {
  result=$?
  compose_test down -v --remove-orphans --rmi local
  if [ "$result" -eq 0 ]; then
    echo "PASS: Market Data (Go, PostgreSQL, CLI, HTTP API, ZIP)"
  else
    echo "FAIL: Market Data (exit $result)" >&2
  fi
}
trap cleanup EXIT
compose_test up -d --wait --build db market-data
compose_test run --build --rm tests
compose_test exec -T market-data sh -eu <<'SH'
  api=http://127.0.0.1:8080/api/v1
  read_api() {
    wget -qO- --header="Authorization: Bearer $MARKET_DATA_API_KEY" "$api/$1"
  }
  wget -qO- http://127.0.0.1:8080/health/ready
  market-data sync --only catalog
  test "$(read_api sync-jobs)" = '[]'
  read_api metrics | grep -q '^market_data_sync_jobs{scope="prices",status="queued"} 0$'

  # Test both import entry points against the same disposable database.
  printf '%s\n' 'currency,rate_date,eur_per_unit' 'USD,2025-01-03,0.812345678901234567' > /tmp/fx_rates.csv
  market-data import --input /tmp/fx_rates.csv --preview | grep -q '"changes":1'
  test "$(read_api fx-rates)" = '[]'
  wget -qO- --header="Authorization: Bearer $MARKET_DATA_ADMIN_KEY" --header="Content-Type: text/csv" \
    --post-file=/tmp/fx_rates.csv "$api/imports/fx_rates" | grep -q '"changes":1'
  read_api status | grep -q '"latestRateDate":"2025-01-03"'
  read_api fx-rates | grep -q '"eurPerUnit":"0.812345678901234567"'
  market-data import --dataset fx_rates --input - < /tmp/fx_rates.csv | grep -q '"changes":0'

  read_api exports/market-data.zip > /tmp/sample.zip
  unzip -l /tmp/sample.zip | grep -q stockify-data/currencies.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/fx_rates.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/instruments.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/organizations.csv
  unzip -l /tmp/sample.zip | grep -q stockify-data/reports.csv
  unzip -p /tmp/sample.zip stockify-data/fx_rates.csv | grep -Fxq 'USD,2025-01-03,0.812345678901234567,MANUAL,'
  market-data export --output /tmp/cli.zip
  cmp /tmp/sample.zip /tmp/cli.zip
SH
