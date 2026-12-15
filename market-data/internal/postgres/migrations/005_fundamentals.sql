-- +goose Up
-- Store provider defaults separately so an offline configuration reload can
-- restore a provider value when a manual override is removed.
CREATE TABLE provider_profile (
    instrument_id bigint NOT NULL REFERENCES instrument,
    provider text NOT NULL CHECK (provider IN ('sec','eodhd')),
    profile jsonb NOT NULL,
    checked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, provider)
);

CREATE TABLE financial_report (
    instrument_id bigint NOT NULL REFERENCES instrument,
    source text NOT NULL CHECK (source ~ '^(SEC\.[0-9]{10}|EODHD\.[A-Z0-9._-]+)$'),
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period text NOT NULL CHECK (fiscal_period IN ('FY','Q1','Q2','Q3','Q4')),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    period_start date,
    period_end date NOT NULL CHECK (period_end BETWEEN '1900-01-01' AND '2100-12-31'),
    published_on date,
    revenue numeric(38,18) CHECK (revenue >= 0),
    operating_income numeric(38,18),
    net_income numeric(38,18),
    total_assets numeric(38,18) CHECK (total_assets >= 0),
    free_cash_flow numeric(38,18),
    eps numeric(38,18),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (period_start <= period_end AND published_on >= period_end),
    CHECK (num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow,eps)>0),
    PRIMARY KEY (instrument_id,source,fiscal_year,fiscal_period,currency)
);
CREATE INDEX financial_report_date ON financial_report(period_end);
CREATE INDEX financial_report_updated ON financial_report(updated_at);
ALTER TABLE sync_run DROP CONSTRAINT sync_run_dataset;
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset IN ('prices','sec','eodhd') AND feed_id IS NOT NULL) OR (dataset='fx' AND feed_id IS NULL)
);
