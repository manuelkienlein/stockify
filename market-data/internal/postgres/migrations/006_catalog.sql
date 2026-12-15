-- +goose Up
-- A committed marker also covers an intentionally empty catalog.
CREATE TABLE catalog_initialization (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    initialized_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE currency (
    code text PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    name varchar(100) NOT NULL DEFAULT '',
    fx_enabled boolean NOT NULL DEFAULT false CHECK (code <> 'EUR' OR NOT fx_enabled)
);
INSERT INTO currency(code)
    SELECT 'EUR' UNION SELECT currency FROM listing UNION SELECT currency FROM financial_report
    UNION SELECT base_currency FROM exchange_rate UNION SELECT quote_currency FROM exchange_rate;
ALTER TABLE listing ADD FOREIGN KEY (currency) REFERENCES currency(code);
ALTER TABLE financial_report ADD FOREIGN KEY (currency) REFERENCES currency(code);
ALTER TABLE exchange_rate ADD FOREIGN KEY (base_currency) REFERENCES currency(code),
                          ADD FOREIGN KEY (quote_currency) REFERENCES currency(code);

-- Existing profile values are retained as manual values. New provider data
-- supplies defaults without writing into the fields edited by the operator.
ALTER TABLE provider_profile ADD COLUMN organization_id bigint REFERENCES organization ON DELETE SET NULL;
UPDATE provider_profile p SET organization_id=i.organization_id FROM instrument i WHERE i.id=p.instrument_id;

CREATE VIEW instrument_details AS
SELECT i.id, i.isin, i.kind, i.organization_id, i.description, i.benchmark, i.expense_ratio_pct,
       i.distribution, i.replication,
       coalesce(nullif(i.name,''), e.profile->>'name', s.profile->>'name',
                (SELECT symbol FROM listing WHERE instrument_id=i.id ORDER BY id LIMIT 1), i.isin) AS name,
       coalesce(i.country_code, e.profile->>'countryCode', s.profile->>'countryCode') AS country_code,
       coalesce(i.sector_code, e.profile->>'sectorCode', s.profile->>'sectorCode') AS sector_code
FROM instrument i
LEFT JOIN provider_profile e ON i.kind='STOCK' AND e.instrument_id=i.id AND e.provider='eodhd'
LEFT JOIN provider_profile s ON i.kind='STOCK' AND s.instrument_id=i.id AND s.provider='sec';

-- Share issuer defaults across share classes. The last nonempty value wins,
-- with EODHD taking precedence over SEC and manual fields over both.
CREATE VIEW organization_details AS
SELECT o.id, o.name, o.sec_cik,
       coalesce(o.country_code, d.fields->>'countryCode') AS country_code,
       coalesce(o.industry_name, d.fields->>'industryName') AS industry_name,
       coalesce(o.description, d.fields->>'description') AS description,
       coalesce(o.website, d.fields->>'website') AS website
FROM organization o LEFT JOIN (
    SELECT p.organization_id, jsonb_object_agg(k.key, k.value ORDER BY p.provider DESC, p.checked_at, p.instrument_id) AS fields
    FROM provider_profile p JOIN instrument i ON i.id=p.instrument_id AND i.organization_id=p.organization_id
    CROSS JOIN LATERAL jsonb_each(p.profile->'organization') k
    WHERE i.kind='STOCK'
    GROUP BY p.organization_id
) d ON d.organization_id=o.id;
