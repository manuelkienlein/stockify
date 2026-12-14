CREATE TABLE instrument_fundamentals (
    instrument_id varchar(96) NOT NULL REFERENCES instrument (id),
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period varchar(2) NOT NULL CHECK (fiscal_period IN ('FY', 'Q1', 'Q2', 'Q3', 'Q4')),
    period_end date NOT NULL CHECK (period_end BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    source varchar(64) NOT NULL CHECK (source ~ '^[A-Z0-9][A-Z0-9._-]*$'),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    revenue numeric(38, 18) CHECK (revenue >= 0),
    operating_income numeric(38, 18),
    net_income numeric(38, 18),
    eps numeric(38, 18),
    pe numeric(38, 18) CHECK (pe > 0),
    total_assets numeric(38, 18) CHECK (total_assets >= 0),
    free_cash_flow numeric(38, 18),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, fiscal_year, fiscal_period, source, currency),
    CHECK (num_nonnulls(revenue, operating_income, net_income, eps, pe, total_assets, free_cash_flow) > 0)
);

CREATE INDEX instrument_fundamentals_by_end_date
    ON instrument_fundamentals (instrument_id, period_end, fiscal_year, fiscal_period, source, currency);

COMMENT ON COLUMN instrument_fundamentals.currency IS 'Reporting currency for monetary values and EPS. P/E is unitless.';
COMMENT ON COLUMN instrument_fundamentals.eps IS 'Earnings per share in currency units per share.';
COMMENT ON COLUMN instrument_fundamentals.pe IS 'Price-to-earnings multiple (unitless).';
