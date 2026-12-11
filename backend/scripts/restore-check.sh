#!/bin/sh
set -eu

if [ "$#" -ne 2 ] || [ ! -r "$1" ]; then
    echo "Usage: sh backend/scripts/restore-check.sh DUMP_FILE stockify_restore_NAME" >&2
    exit 2
fi

dump=$1
target=$2
case "$target" in
    stockify_restore_?*) ;;
    *) echo "Use a fresh database name starting with stockify_restore_" >&2; exit 2 ;;
esac
case "$target" in
    *[!a-z0-9_]*)
        echo "Use lowercase letters, digits and underscores in the target name" >&2
        exit 2
        ;;
esac
if [ "${#target}" -gt 63 ]; then
    echo "The target database name must be at most 63 characters long" >&2
    exit 2
fi

docker compose exec -T db pg_restore --list < "$dump" > /dev/null
docker compose exec -T db sh -c 'exec createdb --username="$POSTGRES_USER" --template=template0 -- "$1"' sh "$target"
docker compose exec -T db sh -c 'exec pg_restore --exit-on-error --single-transaction --no-owner --no-acl --username="$POSTGRES_USER" --dbname="$1"' sh "$target" < "$dump"
docker compose exec -T db sh -c 'exec psql --no-psqlrc --username="$POSTGRES_USER" --dbname="$1" --set=ON_ERROR_STOP=on --command="SELECT (SELECT count(*) FROM portfolio) AS portfolios, (SELECT count(*) FROM ledger_entry) AS entries, (SELECT count(*) FROM market_price) AS prices;"' sh "$target"
