-- Keep concurrent catalog edits and report imports outside the copy-and-switch transaction.
LOCK TABLE instrument, company_financials, instrument_fundamentals IN ACCESS EXCLUSIVE MODE;

-- Retain instrument-specific observations and give shared observations an organization owner.
ALTER TABLE instrument_fundamentals RENAME TO financial_report;
ALTER TABLE financial_report DROP CONSTRAINT instrument_fundamentals_pkey,
    ALTER COLUMN instrument_id DROP NOT NULL,
    DROP CONSTRAINT instrument_fundamentals_has_metric,
    DROP CONSTRAINT instrument_fundamentals_period_end_check,
    DROP CONSTRAINT instrument_fundamentals_source_check,
    DROP CONSTRAINT instrument_fundamentals_currency_check,
    ADD COLUMN organization_id bigint REFERENCES organization(id),
    ADD COLUMN id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ADD CONSTRAINT financial_report_owner CHECK (num_nonnulls(organization_id,instrument_id)=1),
    -- V7 allowed metadata-only company periods and free-form source identifiers/currencies.
    -- Preserve those observations while retaining the original instrument constraints.
    ADD CHECK (instrument_id IS NULL OR (
        period_end BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
        AND source ~ '^[A-Z0-9][A-Z0-9._-]*$' AND currency ~ '^[A-Z]{3}$'
        AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,
            book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,
            free_cash_flow_margin,price_book,dividend_yield)>0
    )),
    ADD UNIQUE (instrument_id,fiscal_year,fiscal_period,source,currency),
    ADD UNIQUE (organization_id,fiscal_year,fiscal_period,source,currency),
    ADD CHECK (organization_id IS NULL OR num_nonnulls(eps,pe,book_value_per_share,dividend_per_share,
        revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield)=0);

INSERT INTO financial_report (organization_id,fiscal_year,fiscal_period,period_end,published_on,source,currency,
    revenue,operating_income,net_income,total_assets,free_cash_flow)
SELECT organization_id,fiscal_year,fiscal_period,period_end,published_on,source,currency,
    revenue,operating_income,net_income,total_assets,free_cash_flow FROM company_financials;

CREATE OR REPLACE FUNCTION adopt_company_reports() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO financial_report (organization_id,fiscal_year,fiscal_period,period_end,published_on,
        source,currency,revenue,operating_income,net_income,total_assets,free_cash_flow)
    SELECT NEW.issuer_id,fiscal_year,fiscal_period,period_end,published_on,source,currency,
        revenue,operating_income,net_income,total_assets,free_cash_flow
    FROM financial_report WHERE instrument_id=NEW.id
      AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow)>0
    ON CONFLICT DO NOTHING;
    IF EXISTS (
        SELECT 1 FROM financial_report f JOIN financial_report c
        USING (fiscal_year,fiscal_period,source,currency)
        WHERE f.instrument_id=NEW.id AND c.organization_id=NEW.issuer_id
          AND num_nonnulls(f.revenue,f.operating_income,f.net_income,f.total_assets,f.free_cash_flow)>0
          AND ROW(f.period_end,f.revenue,f.operating_income,f.net_income,f.total_assets,f.free_cash_flow)
              IS DISTINCT FROM ROW(c.period_end,c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow)
    ) THEN
        RAISE EXCEPTION 'Conflicting historical reports for the same issuer, period and source' USING ERRCODE='P0001';
    END IF;
    DELETE FROM financial_report WHERE instrument_id=NEW.id AND eps IS NULL AND pe IS NULL
        AND book_value_per_share IS NULL AND dividend_per_share IS NULL
        AND num_nonnulls(revenue_growth, operating_margin, net_margin, free_cash_flow_margin, price_book, dividend_yield)=0;
    UPDATE financial_report SET revenue=NULL,operating_income=NULL,net_income=NULL,total_assets=NULL,free_cash_flow=NULL
        WHERE instrument_id=NEW.id;
    RETURN NEW;
END $$;

CREATE OR REPLACE VIEW reported_fundamentals AS
WITH company AS (
    SELECT i.id AS instrument_id, r.organization_id, r.fiscal_year, r.fiscal_period, r.source, r.currency,
           r.period_end, r.published_on, r.revenue, r.operating_income, r.net_income, r.total_assets, r.free_cash_flow FROM financial_report r JOIN instrument i ON i.issuer_id=r.organization_id
    WHERE i.kind='STOCK'
)
SELECT instrument_id,fiscal_year,fiscal_period,source,currency,
       coalesce(c.period_end, f.period_end) period_end,
       CASE WHEN c.organization_id IS NULL THEN f.revenue ELSE c.revenue END revenue,
       CASE WHEN c.organization_id IS NULL THEN f.operating_income ELSE c.operating_income END operating_income,
       CASE WHEN c.organization_id IS NULL THEN f.net_income ELSE c.net_income END net_income,
       CASE WHEN c.organization_id IS NULL THEN f.total_assets ELSE c.total_assets END total_assets,
       CASE WHEN c.organization_id IS NULL THEN f.free_cash_flow ELSE c.free_cash_flow END free_cash_flow,
       f.eps, f.pe,coalesce(c.published_on,f.published_on) published_on,
       f.book_value_per_share, f.dividend_per_share,
       f.revenue_growth, f.operating_margin, f.net_margin, f.free_cash_flow_margin, f.price_book, f.dividend_yield
FROM company c FULL JOIN (SELECT * FROM financial_report WHERE instrument_id IS NOT NULL) f USING(instrument_id,fiscal_year,fiscal_period,source,currency);

DROP TABLE company_financials;

ALTER TABLE listing RENAME TO market_listing;
ALTER TABLE price_feed RENAME TO market_price_feed;

CREATE OR REPLACE FUNCTION check_sync_feed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.feed_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id AND f.source LIKE 'EODHD.%'
    ) THEN
        RAISE EXCEPTION 'Sync feed must belong to this instrument and provider' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION ensure_price_feed(asset varchar, provider_source varchar, denomination varchar)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    listing_key bigint;
    feed_key bigint;
    code text := CASE WHEN provider_source LIKE 'EODHD.%' THEN substr(provider_source,7) END;
BEGIN
    INSERT INTO market_listing(instrument_id, venue, symbol, currency)
    SELECT id, coalesce(substring(code from '[^.]+$'),'UNSPECIFIED'),
           coalesce(regexp_replace(code,'\.[^.]+$',''),id), denomination FROM instrument WHERE id=asset
    ON CONFLICT (instrument_id,venue,symbol,currency) DO UPDATE SET currency=excluded.currency
    RETURNING id INTO listing_key;
    INSERT INTO market_price_feed(listing_id,source) VALUES(listing_key,provider_source)
    ON CONFLICT(listing_id,source) DO UPDATE SET source=excluded.source RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;

ALTER TABLE organization ADD COLUMN sec_cik varchar(10)
    CHECK (sec_cik ~ '^[0-9]{10}$' AND sec_cik <> '0000000000');

-- Adopt an existing SEC identifier only when the available observations agree.
UPDATE organization o SET sec_cik=inferred.cik
FROM (
    SELECT i.issuer_id,substring(min(r.source) FROM 5) cik
    FROM instrument i JOIN reported_fundamentals r ON r.instrument_id=i.id
    WHERE i.kind='STOCK' AND r.source ~ '^SEC[.][0-9]{10}$' AND r.source<>'SEC.0000000000'
    GROUP BY i.issuer_id HAVING count(DISTINCT r.source)=1
) inferred WHERE o.id=inferred.issuer_id;

CREATE TABLE financial_report_import (
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    source varchar(64) NOT NULL,
    last_imported_at timestamptz NOT NULL,
    PRIMARY KEY (instrument_id,source)
);
