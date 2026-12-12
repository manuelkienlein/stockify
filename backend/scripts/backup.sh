#!/bin/sh
set -eu
umask 077

if [ "$#" -ne 1 ]; then
    echo "Usage: sh backend/scripts/backup.sh DUMP_FILE" >&2
    exit 2
fi

dump=$1
case "$dump" in /*) ;; *) dump="./$dump" ;; esac
if [ -e "$dump" ] || [ -L "$dump" ]; then
    echo "Backup target already exists: $dump" >&2
    exit 2
fi

tmp=$(mktemp "$(dirname "$dump")/.stockify-backup.XXXXXXXX")
trap 'rm -f "$tmp"' EXIT
trap 'exit 1' HUP INT TERM
if [ "${STOCKIFY_NATIVE_PG:-0}" = 1 ]; then
    pg_dump --format=custom --no-owner --no-acl --dbname="${PGDATABASE:?Set PGDATABASE for a native backup}" > "$tmp"
else
    docker compose exec -T db sh -c 'exec pg_dump --format=custom --no-owner --no-acl --username="$POSTGRES_USER" --dbname="$POSTGRES_DB"' > "$tmp"
fi
ln "$tmp" "$dump"
echo "Backup written to $dump"
