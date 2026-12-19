-- +goose Up
-- Existing instruments keep their identity. A ticker can be shared across
-- markets and must never be used to infer a listing or a price source.
ALTER TABLE instrument
    ADD COLUMN wkn text UNIQUE CHECK (wkn IS NULL OR (isin IS NOT NULL AND wkn ~ '^[A-Z0-9]{6}$')),
    ADD COLUMN ticker text CHECK (ticker ~ '^[A-Z0-9][A-Z0-9._-]{0,39}$');

CREATE INDEX instrument_ticker ON instrument (ticker) WHERE ticker IS NOT NULL;

-- Two different initial schemas shipped under version 1. Detect them by
-- their columns. Keep view identities, grants, dependents and column positions.
-- +goose StatementBegin
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_attribute WHERE attrelid='sync_job'::regclass AND attname='archived_runs') THEN
        ALTER TABLE sync_job RENAME COLUMN archived_runs TO pruned_runs;
        ALTER TABLE sync_job RENAME COLUMN archived_failed TO pruned_failed_runs;
        ALTER TABLE sync_job RENAME COLUMN archived_rows TO pruned_rows_written;
    END IF;

    IF NOT EXISTS (SELECT FROM pg_attribute WHERE attrelid='organization_details'::regclass AND attname='catalog_updated_at') THEN
        CREATE OR REPLACE VIEW organization_details AS
        SELECT o.id, o.name, o.sec_cik,
               coalesce(o.country_code, d.fields->>'countryCode') AS country_code,
               coalesce(o.industry_name, d.fields->>'industryName') AS industry_name,
               coalesce(o.description, d.fields->>'description') AS description,
               coalesce(o.website, d.fields->>'website') AS website,
               o.catalog_updated_at
        FROM organization o LEFT JOIN (
            SELECT p.organization_id, jsonb_object_agg(k.key, k.value ORDER BY p.provider DESC, p.checked_at, p.instrument_id) AS fields
            FROM provider_profile p JOIN instrument i ON i.id=p.instrument_id AND i.organization_id=p.organization_id
            CROSS JOIN LATERAL jsonb_each(p.profile->'organization') k
            WHERE i.kind='STOCK'
            GROUP BY p.organization_id
        ) d ON d.organization_id=o.id;
    END IF;

    -- PostgreSQL only allows new view columns at the end. In the first
    -- version, column 3 is kind and the view has no asset_code or timestamp.
    IF EXISTS (SELECT FROM pg_attribute WHERE attrelid='instrument_details'::regclass AND attnum=3 AND attname='kind') THEN
        CREATE OR REPLACE VIEW instrument_details AS
        SELECT i.id, i.isin, i.kind, i.organization_id, i.description, i.benchmark, i.expense_ratio_pct,
               i.distribution, i.replication,
               coalesce(nullif(i.name,''), e.profile->>'name', s.profile->>'name',
                        (SELECT symbol FROM listing WHERE instrument_id=i.id ORDER BY id LIMIT 1), i.isin) AS name,
               coalesce(i.country_code, e.profile->>'countryCode', s.profile->>'countryCode') AS country_code,
               coalesce(i.sector_code, e.profile->>'sectorCode', s.profile->>'sectorCode') AS sector_code,
               i.asset_code, i.catalog_updated_at, i.wkn, i.ticker
        FROM instrument i
        LEFT JOIN provider_profile e ON i.kind='STOCK' AND e.instrument_id=i.id AND e.provider='eodhd'
        LEFT JOIN provider_profile s ON i.kind='STOCK' AND s.instrument_id=i.id AND s.provider='sec';
    ELSE
        CREATE OR REPLACE VIEW instrument_details AS
        SELECT i.id, i.isin, i.asset_code, i.kind, i.organization_id, i.description, i.benchmark, i.expense_ratio_pct,
               i.distribution, i.replication, i.catalog_updated_at,
               coalesce(nullif(i.name,''), e.profile->>'name', s.profile->>'name',
                        (SELECT symbol FROM listing WHERE instrument_id=i.id ORDER BY id LIMIT 1), i.isin) AS name,
               coalesce(i.country_code, e.profile->>'countryCode', s.profile->>'countryCode') AS country_code,
               coalesce(i.sector_code, e.profile->>'sectorCode', s.profile->>'sectorCode') AS sector_code,
               i.wkn, i.ticker
        FROM instrument i
        LEFT JOIN provider_profile e ON i.kind='STOCK' AND e.instrument_id=i.id AND e.provider='eodhd'
        LEFT JOIN provider_profile s ON i.kind='STOCK' AND s.instrument_id=i.id AND s.provider='sec';
    END IF;
END $$;
-- +goose StatementEnd
