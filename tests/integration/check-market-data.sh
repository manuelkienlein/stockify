#!/bin/sh
# Run against the disposable CI stack with scheduled jobs disabled.
set -eu
stack() { docker compose --profile market-data "$@"; }
base="http://127.0.0.1:${MARKET_DATA_PORT:-8081}"
auth="Authorization: Bearer ${MARKET_DATA_API_KEY:?}"

# A second provisioning run must preserve the existing database and grants.
stack run --rm --no-deps -T market-data-init
stockify_sql() { stack exec -T db psql -X -U stockify -d stockify -Atv ON_ERROR_STOP=1 -c "$1"; }
stockify_sql "SELECT to_regclass('public.portfolio') IS NOT NULL
                 AND to_regclass('public.daily_price') IS NULL" | grep -qx t
case "${1:-release}" in
  dev)
    db_user=stockify
    db_password=${STOCKIFY_DB_PASSWORD:?}
    stockify_sql "SELECT NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'marketdata')" | grep -qx t
    ;;
  release)
    db_user=marketdata
    db_password=${MARKET_DATA_DB_PASSWORD:?}
    stockify_sql "SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
                    AND NOT has_table_privilege('marketdata', 'public.portfolio', 'SELECT')
                  FROM pg_roles WHERE rolname = 'marketdata'" | grep -qx t
    ;;
  *) exit 2 ;;
esac
stack exec -T -e PGPASSWORD="$db_password" db \
  psql -X -h 127.0.0.1 -U "$db_user" -d marketdata -Atv ON_ERROR_STOP=1 -c "
    SELECT current_user = pg_get_userbyid(datdba)
       AND (SELECT tableowner = current_user FROM pg_tables
            WHERE schemaname = 'public' AND tablename = 'daily_price')
       AND to_regclass('public.exchange_rate') IS NOT NULL
       AND to_regclass('public.portfolio') IS NULL
    FROM pg_database WHERE datname = current_database()" | grep -qx t

curl -fsS "$base/health/ready" | jq -e '.status == "ready"'
test "$(curl -sS -o /dev/null -w '%{http_code}' "$base/api/v1/prices")" = 401
curl -fsS -H "$auth" "$base/api/v1/listings" | jq -e 'length > 0'
curl -fsS -H "$auth" "$base/api/v1/prices" | jq -e '. == []'
archive=$(mktemp)
trap 'rm -f "$archive"' EXIT
curl -fsS -H "$auth" "$base/api/v1/exports/market-data.zip" -o "$archive"
unzip -t "$archive" stockify-data/instruments.csv stockify-data/prices.csv stockify-data/fx_rates.csv
unzip -p "$archive" stockify-data/instruments.csv | grep -qx 'isin,symbol,name,kind,currency'
