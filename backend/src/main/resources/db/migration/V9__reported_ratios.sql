ALTER TABLE instrument_fundamentals
    ADD COLUMN revenue_growth numeric(38,18),
    ADD COLUMN operating_margin numeric(38,18),
    ADD COLUMN net_margin numeric(38,18),
    ADD COLUMN free_cash_flow_margin numeric(38,18),
    ADD COLUMN price_book numeric(38,18) CHECK (price_book > 0),
    ADD COLUMN dividend_yield numeric(38,18) CHECK (dividend_yield >= 0 AND fiscal_period = 'FY' OR dividend_yield IS NULL),
    DROP CONSTRAINT instrument_fundamentals_has_metric,
    ADD CONSTRAINT instrument_fundamentals_has_metric CHECK (
        num_nonnulls(revenue, operating_income, net_income, eps, pe, total_assets, free_cash_flow,
                     book_value_per_share, dividend_per_share, revenue_growth, operating_margin, net_margin,
                     free_cash_flow_margin, price_book, dividend_yield) > 0
    );

CREATE OR REPLACE FUNCTION adopt_company_reports() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO company_financials (organization_id,fiscal_year,fiscal_period,period_end,published_on,
        source,currency,revenue,operating_income,net_income,total_assets,free_cash_flow)
    SELECT NEW.issuer_id,fiscal_year,fiscal_period,period_end,published_on,source,currency,
        revenue,operating_income,net_income,total_assets,free_cash_flow
    FROM instrument_fundamentals WHERE instrument_id=NEW.id
      AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow)>0
    ON CONFLICT DO NOTHING;
    IF EXISTS (
        SELECT 1 FROM instrument_fundamentals f JOIN company_financials c
        USING (fiscal_year,fiscal_period,source,currency)
        WHERE f.instrument_id=NEW.id AND c.organization_id=NEW.issuer_id
          AND num_nonnulls(f.revenue,f.operating_income,f.net_income,f.total_assets,f.free_cash_flow)>0
          AND ROW(f.period_end,f.revenue,f.operating_income,f.net_income,f.total_assets,f.free_cash_flow)
              IS DISTINCT FROM ROW(c.period_end,c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow)
    ) THEN
        RAISE EXCEPTION 'Conflicting historical reports for the same issuer, period and source' USING ERRCODE='P0001';
    END IF;
    DELETE FROM instrument_fundamentals WHERE instrument_id=NEW.id AND eps IS NULL AND pe IS NULL
        AND book_value_per_share IS NULL AND dividend_per_share IS NULL
        AND num_nonnulls(revenue_growth, operating_margin, net_margin, free_cash_flow_margin, price_book, dividend_yield)=0;
    UPDATE instrument_fundamentals SET revenue=NULL,operating_income=NULL,net_income=NULL,total_assets=NULL,free_cash_flow=NULL
        WHERE instrument_id=NEW.id;
    RETURN NEW;
END $$;

CREATE OR REPLACE VIEW reported_fundamentals AS
WITH company AS (
    SELECT i.id AS instrument_id, r.* FROM company_financials r JOIN instrument i ON i.issuer_id=r.organization_id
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
FROM company c FULL JOIN instrument_fundamentals f USING(instrument_id,fiscal_year,fiscal_period,source,currency);
