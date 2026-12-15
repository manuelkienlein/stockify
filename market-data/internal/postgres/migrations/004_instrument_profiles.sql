-- +goose Up
CREATE TABLE organization (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name varchar(200) NOT NULL UNIQUE CHECK (btrim(name) <> ''),
    sec_cik text UNIQUE CHECK (sec_cik ~ '^[0-9]{10}$' AND sec_cik <> '0000000000'),
    country_code text CHECK (country_code ~ '^[A-Z]{2}$'),
    industry_name varchar(100),
    description text,
    website text
);

ALTER TABLE instrument
    ADD COLUMN organization_id bigint REFERENCES organization,
    ADD COLUMN country_code text CHECK (country_code ~ '^[A-Z]{2}$'),
    ADD COLUMN sector_code text CHECK (sector_code ~ '^[A-Z][A-Z0-9_]{0,99}$'),
    ADD COLUMN description text,
    ADD COLUMN benchmark varchar(200),
    ADD COLUMN expense_ratio_pct numeric CHECK (expense_ratio_pct BETWEEN 0 AND 100 AND scale(expense_ratio_pct) <= 5),
    ADD COLUMN distribution text CHECK (distribution IN ('ACCUMULATING','DISTRIBUTING')),
    ADD COLUMN replication varchar(100),
    ADD CONSTRAINT fund_details CHECK (
        kind IN ('ETF','BOND_ETF','FUND') OR num_nonnulls(benchmark,expense_ratio_pct,distribution,replication)=0
    );
CREATE INDEX instrument_organization ON instrument(organization_id);
