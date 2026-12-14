#!/bin/sh
# The backend must use the same disposable database. Missing catalogue IDs prevent external API calls.
set -eu

query() {
  case "${STOCKIFY_TEST_DB:-}" in
    stockify_test_*) psql -X -qAt -v ON_ERROR_STOP=1 -d "$STOCKIFY_TEST_DB" ;;
    '')
      [ "${GITHUB_ACTIONS:-}" = true ] || { echo "Set STOCKIFY_TEST_DB to a disposable stockify_test_* database." >&2; exit 1; }
      docker compose exec -T db sh -c 'exec psql -X -qAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
      ;;
    *) echo "STOCKIFY_TEST_DB must start with stockify_test_" >&2; exit 1 ;;
  esac
}

run_id=$(query <<'SQL'
BEGIN;
INSERT INTO market_sync_run (id, mode, scheduled, lease_id, lease_until)
VALUES (gen_random_uuid(), 'PRICES', true, gen_random_uuid(), now() - interval '1 minute')
RETURNING id \gset
INSERT INTO market_sync_item (run_id, position, instrument_id, mapping_hash, state, saved)
VALUES (:'id', 0, 'ci-completed', repeat('a',64), 'SAVED', 17),
       (:'id', 1, 'ci-interrupted', repeat('b',64), NULL, 0),
       (:'id', 2, 'ci-pending', repeat('c',64), NULL, 0);
COMMIT;
SELECT :'id';
SQL
)
for attempt in $(seq 1 25); do
  state=$(query <<SQL
SELECT state FROM market_sync_run WHERE id = '$run_id';
SQL
)
  if [ "$state" = FINISHED ]; then break; fi
  sleep 1
done
[ "$state" = FINISHED ] || { echo "Interrupted job did not finish" >&2; exit 1; }
results=$(query <<SQL
SELECT state, saved, interruptions FROM market_sync_item WHERE run_id = '$run_id' ORDER BY position;
SQL
)
[ "$results" = 'SAVED|17|0
FAILED|0|1
FAILED|0|0' ] || { echo "Unexpected persisted outcomes: $results" >&2; exit 1; }
echo "Worker reclaimed the expired lease and preserved the completed item."
