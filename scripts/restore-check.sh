#!/bin/sh
set -eu

if [ "$#" -ne 2 ] || [ ! -r "$1" ]; then
    echo "Usage: sh scripts/restore-check.sh DUMP_FILE stockify_restore_NAME" >&2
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

if [ "${STOCKIFY_NATIVE_PG:-0}" = 1 ]; then
    pg_restore --list < "$dump" > /dev/null
    createdb --template=template0 -- "$target"
    pg_restore --exit-on-error --single-transaction --no-owner --no-acl --dbname="$target" < "$dump"
    run_checks() { psql -X -v ON_ERROR_STOP=1 -d "$target"; }
else
    docker compose exec -T db pg_restore --list < "$dump" > /dev/null
    docker compose exec -T db sh -c 'exec createdb --username="$POSTGRES_USER" --template=template0 -- "$1"' sh "$target"
    docker compose exec -T db sh -c 'exec pg_restore --exit-on-error --single-transaction --no-owner --no-acl --username="$POSTGRES_USER" --dbname="$1"' sh "$target" < "$dump"
    run_checks() {
        docker compose exec -T db sh -c 'exec psql --no-psqlrc --username="$POSTGRES_USER" --dbname="$1" --set=ON_ERROR_STOP=on' sh "$target"
    }
fi
run_checks <<'SQL'
BEGIN READ ONLY;
SELECT (SELECT count(*) FROM portfolio) AS portfolios,
       (SELECT count(*) FROM ledger_entry) AS entries,
       (SELECT count(*) FROM market_price) AS prices;
SELECT to_regclass('report_revision') IS NOT NULL AS versioned \gset
\if :versioned
DO $$
BEGIN
    IF EXISTS (
        SELECT FROM report_revision r JOIN report_series s ON s.id=r.series_id
        LEFT JOIN company_figures c ON c.revision_id=r.id
        LEFT JOIN share_figures a ON a.revision_id=r.id
        WHERE num_nonnulls(c.revision_id,a.revision_id)<>1
           OR (s.instrument_id IS NULL)<>(c.revision_id IS NOT NULL)
    ) THEN RAISE EXCEPTION 'Missing or inconsistent revision payload'; END IF;
    IF EXISTS (
        SELECT FROM report_series s JOIN report_period p ON p.id=s.period_id
        JOIN instrument i ON i.id=s.instrument_id
        WHERE p.archived_at IS NULL AND (p.unassigned_instrument_id IS DISTINCT FROM i.id
            AND (p.organization_id IS NULL OR i.kind<>'STOCK' OR p.organization_id IS DISTINCT FROM i.issuer_id))
    ) THEN RAISE EXCEPTION 'Report and class have different owners'; END IF;
    IF (SELECT count(*) FROM instrument_price)<>(SELECT count(*) FROM market_price) THEN
        RAISE EXCEPTION 'Price catalog lost observations';
    END IF;
END $$;
-- Dumps from V18 through V20 use the original archive name.
SELECT CASE WHEN to_regclass('financial_report_export') IS NOT NULL
            THEN 'financial_report' ELSE 'financial_report_v14' END AS report_archive \gset
SELECT (SELECT count(*) FROM report_revision) AS revisions,
       (SELECT count(*) FROM reported_fundamentals) AS instrument_reports,
       (SELECT count(*) FROM :"report_archive") AS archived_reports;
\endif
SELECT to_regclass('corporate_action') IS NOT NULL AS phase_six \gset
\if :phase_six
DO $$
DECLARE
    invalid_fx boolean;
BEGIN
    IF EXISTS (
        SELECT FROM portfolio p CROSS JOIN LATERAL portfolio_splits(p.id) s
        JOIN ledger_entry l ON l.id=s.entry_id
        WHERE s.state='APPLIED' AND l.quantity<>s.after_units-s.before_units
    ) THEN RAISE EXCEPTION 'Split quantity disagrees with opening balance'; END IF;
    IF to_regclass('eur_instrument_price') IS NOT NULL THEN
        -- V19-V38 valued all portfolios in EUR.
        SELECT EXISTS (
            SELECT FROM eur_instrument_price WHERE original_currency<>'EUR'
              AND (rate_date IS NULL OR rate_date > quote_date)
        ) INTO invalid_fx;
    ELSE
        -- V39+ resolves each currency pair as of the quote date. A missing rate returns no row.
        WITH quotes AS (
            SELECT DISTINCT currency, quote_date FROM instrument_price
        ), bases AS (
            SELECT DISTINCT c.code FROM portfolio p JOIN currency c ON c.id=p.base_currency_id
        )
        SELECT EXISTS (
            SELECT FROM quotes q JOIN bases b ON b.code<>q.currency
            CROSS JOIN LATERAL fx_conversion(q.currency,b.code,q.quote_date) f
            WHERE f.rate_date IS NULL OR f.rate_date > q.quote_date
        ) INTO invalid_fx;
    END IF;
    IF invalid_fx THEN RAISE EXCEPTION 'Invalid historical FX data'; END IF;
END $$;
SELECT (SELECT count(*) FROM corporate_action) AS actions,
       (SELECT count(*) FROM fx_rate) AS rates,
       (SELECT count(*) FROM ledger_entry WHERE original_currency_id IS NOT NULL) AS foreign_bookings;
\endif
COMMIT;
SQL
