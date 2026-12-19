-- +goose Up
-- Materialize the previously visible stock profile once. Do not copy a
-- listing symbol or an ISIN into a missing name: it must remain fillable.
UPDATE instrument i
SET name=coalesce(nullif(i.name,''),p.name,''),
    country_code=d.country_code, sector_code=d.sector_code
FROM instrument_details d
JOIN (
    SELECT instrument_id,
           coalesce(max(nullif(profile->>'name','')) FILTER (WHERE provider='eodhd'),
                    max(nullif(profile->>'name','')) FILTER (WHERE provider='sec')) AS name
    FROM provider_profile GROUP BY instrument_id
) p ON p.instrument_id=d.id
WHERE i.id=d.id AND i.kind='STOCK'
  AND ((i.name='' AND p.name IS NOT NULL) OR i.country_code IS DISTINCT FROM d.country_code
       OR i.sector_code IS DISTINCT FROM d.sector_code);

UPDATE organization o
SET country_code=d.country_code, industry_name=d.industry_name,
    description=d.description, website=d.website
FROM organization_details d
WHERE o.id=d.id AND (o.country_code,o.industry_name,o.description,o.website)
    IS DISTINCT FROM (d.country_code,d.industry_name,d.description,d.website);

-- Never cascade to user-defined views. An external dependency must be
-- migrated explicitly before this transaction can retire the old model.
DROP VIEW instrument_details, organization_details;
DROP TABLE provider_profile;
DROP FUNCTION stamp_profile_change();
DROP TRIGGER issuer_change ON instrument;
DROP FUNCTION stamp_issuer_change();

ALTER TABLE sync_job DROP CONSTRAINT sync_job_scope_check;
ALTER TABLE sync_job ADD CONSTRAINT sync_job_scope_check
    CHECK (scope IN ('prices','fx','sec','eodhd','metadata_sec','metadata_eodhd'));
ALTER TABLE sync_run DROP CONSTRAINT sync_run_dataset;
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset IN ('prices','splits') AND feed_id IS NOT NULL AND instrument_id IS NULL) OR
    (dataset IN ('sec','eodhd','metadata_sec','metadata_eodhd') AND instrument_id IS NOT NULL) OR
    (dataset='fx' AND feed_id IS NULL AND instrument_id IS NULL)
);
