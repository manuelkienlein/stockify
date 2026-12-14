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
curl -fsS -H "$auth" "$base/api/v1/prices" | jq -e '. == []'
curl -fsS -H "$auth" "$base/api/v1/listings?isin=US0231351067" | jq -e '.[0].feeds[0].providerSymbol == "AMZN.US"'
curl -fsS -H "$auth" "$base/api/v1/organizations?isin=US0231351067" | jq -e 'length == 1 and .[0].secCik == "0001018724"'
archive=$(mktemp)
cookies=$(mktemp)
trap 'rm -f "$archive" "$cookies"' EXIT
curl -fsS -H "$auth" "$base/api/v1/exports/market-data.zip" -o "$archive"
unzip -t "$archive" stockify-data/instruments.csv stockify-data/organizations.csv stockify-data/prices.csv stockify-data/fx_rates.csv
unzip -p "$archive" stockify-data/instruments.csv | grep -qx 'isin,symbol,name,kind,currency,organization_name,sec_cik,country_code,sector_code,description,benchmark,expense_ratio_pct,distribution,replication'
unzip -p "$archive" stockify-data/organizations.csv | grep -q '^"Amazon.com, Inc.",0001018724,US,'

# The disposable development stack has a smoke-test admin. Exercise Core's
# actual CSV readers in preview mode without installing any data.
if [ "${1:-release}" = dev ] && [ -n "${STOCKIFY_SMOKE_PASSWORD:-}" ]; then
  api="http://127.0.0.1:${STOCKIFY_API_PORT:-8080}/api/v1"
  jq -nc '{email:env.STOCKIFY_SMOKE_EMAIL,password:env.STOCKIFY_SMOKE_PASSWORD}' |
    curl -fsS -c "$cookies" -H 'X-Stockify-Request: 1' -H 'Content-Type: application/json' --data-binary @- "$api/sessions" >/dev/null
  curl -fsS -b "$cookies" -H 'X-Stockify-Request: 1' -H 'Content-Type: application/zip' \
    --data-binary "@$archive" "$api/catalog/exchange/import/zip?preview=true" |
    jq -e 'any(.[]; .dataset == "ORGANIZATIONS") and any(.[]; .dataset == "INSTRUMENTS")'
fi
