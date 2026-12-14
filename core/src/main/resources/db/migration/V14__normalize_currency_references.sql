-- IDs introduced and backfilled by V13 are the authoritative references.
DROP VIEW instrument_catalog;
DROP VIEW instrument_price;
DROP VIEW reported_fundamentals;

DROP TRIGGER assign_currency ON instrument;
ALTER TABLE instrument DROP COLUMN currency,
    ADD FOREIGN KEY (currency_id) REFERENCES currency(id);
DROP TRIGGER assign_currency ON market_listing;
ALTER TABLE market_listing DROP COLUMN currency,
    ADD FOREIGN KEY (currency_id) REFERENCES currency(id);
DROP TRIGGER assign_currency ON ledger_entry;
ALTER TABLE ledger_entry DROP COLUMN currency,
    ADD FOREIGN KEY (currency_id) REFERENCES currency(id);
DROP TRIGGER assign_currency ON portfolio;
ALTER TABLE portfolio DROP COLUMN base_currency,
    ADD FOREIGN KEY (base_currency_id) REFERENCES currency(id);
DROP TRIGGER assign_currency ON financial_report;
ALTER TABLE financial_report DROP COLUMN currency,
    ADD FOREIGN KEY (currency_id) REFERENCES currency(id);

DROP FUNCTION assign_currency_id(), assign_base_currency_id();
ALTER TABLE currency DROP CONSTRAINT currency_id_code_key;

CREATE FUNCTION currency_code(key bigint) RETURNS varchar LANGUAGE sql STABLE STRICT AS $$
    SELECT code FROM currency WHERE id=key
$$;

-- Codes identify currencies across installations. Display names and symbols can change.
CREATE FUNCTION keep_currency_code() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A currency code cannot be reassigned' USING ERRCODE='23514';
END $$;
CREATE TRIGGER immutable_currency_code BEFORE UPDATE OF code ON currency
FOR EACH ROW WHEN (OLD.code IS DISTINCT FROM NEW.code) EXECUTE FUNCTION keep_currency_code();

-- These rules depend on another table. Validate at write time rather than
-- putting catalog lookups in CHECK expressions that would also run during restore.
CREATE FUNCTION validate_currency_reference() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    denomination bigint;
    code varchar;
BEGIN
    IF TG_TABLE_NAME='portfolio' THEN denomination := NEW.base_currency_id;
    ELSE denomination := NEW.currency_id;
    END IF;
    SELECT c.code INTO code FROM currency c WHERE c.id=denomination;
    IF (TG_ARGV[0]='EUR' AND code<>'EUR') OR (TG_ARGV[0]='ISO' AND code !~ '^[A-Z]{3}$') THEN
        RAISE EXCEPTION 'Invalid currency % for %',code,TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id ON ledger_entry
FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('EUR');
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF base_currency_id ON portfolio
FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('EUR');
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id ON instrument
FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id ON market_listing
FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id,instrument_id ON financial_report
FOR EACH ROW WHEN (NEW.instrument_id IS NOT NULL) EXECUTE FUNCTION validate_currency_reference('ISO');

ALTER TABLE market_listing
    ADD UNIQUE(instrument_id,venue,symbol,currency_id);
ALTER TABLE financial_report
    ADD UNIQUE(instrument_id,fiscal_year,fiscal_period,source,currency_id),
    ADD UNIQUE(organization_id,fiscal_year,fiscal_period,source,currency_id),
    ADD CHECK (instrument_id IS NULL OR (
        period_end BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
        AND source ~ '^[A-Z0-9][A-Z0-9._-]*$'
        AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,
            book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,
            free_cash_flow_margin,price_book,dividend_yield)>0
    ));
CREATE INDEX financial_report_by_end_date
    ON financial_report(instrument_id,period_end,fiscal_year,fiscal_period,source,currency_id);

CREATE VIEW instrument_price AS
SELECT l.instrument_id,c.code AS currency,f.source,p.* FROM market_price p
JOIN market_price_feed f ON f.id=p.feed_id JOIN market_listing l ON l.id=f.listing_id
JOIN currency c ON c.id=l.currency_id;

CREATE OR REPLACE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,denomination.code AS currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,q.close_price,q.quote_date,q.currency quote_currency
FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN country domicile ON domicile.id=i.country_id
LEFT JOIN industry branch ON branch.id=o.industry_id
LEFT JOIN sector parent ON parent.id=branch.sector_id
LEFT JOIN sector explicit_sector ON explicit_sector.id=i.sector_id
LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM instrument_valuation
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,(p.source='MANUAL') DESC,(p.feed_id=s.feed_id) DESC NULLS LAST,p.feed_id LIMIT 1
) q ON true;

CREATE OR REPLACE FUNCTION adopt_company_reports() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO financial_report (organization_id,fiscal_year,fiscal_period,period_end,published_on,
        source,currency_id,revenue,operating_income,net_income,total_assets,free_cash_flow)
    SELECT NEW.issuer_id,fiscal_year,fiscal_period,period_end,published_on,source,currency_id,
        revenue,operating_income,net_income,total_assets,free_cash_flow
    FROM financial_report WHERE instrument_id=NEW.id
      AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow)>0
    ON CONFLICT DO NOTHING;
    IF EXISTS (
        SELECT 1 FROM financial_report f JOIN financial_report c
        USING (fiscal_year,fiscal_period,source,currency_id)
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
    SELECT i.id AS instrument_id, r.organization_id, r.fiscal_year, r.fiscal_period, r.source, r.currency_id,
           r.period_end, r.published_on, r.revenue, r.operating_income, r.net_income, r.total_assets, r.free_cash_flow FROM financial_report r JOIN instrument i ON i.issuer_id=r.organization_id
    WHERE i.kind='STOCK'
)
SELECT instrument_id,fiscal_year,fiscal_period,source,currency_code(currency_id) AS currency,
       coalesce(c.period_end, f.period_end) period_end,
       CASE WHEN c.organization_id IS NULL THEN f.revenue ELSE c.revenue END revenue,
       CASE WHEN c.organization_id IS NULL THEN f.operating_income ELSE c.operating_income END operating_income,
       CASE WHEN c.organization_id IS NULL THEN f.net_income ELSE c.net_income END net_income,
       CASE WHEN c.organization_id IS NULL THEN f.total_assets ELSE c.total_assets END total_assets,
       CASE WHEN c.organization_id IS NULL THEN f.free_cash_flow ELSE c.free_cash_flow END free_cash_flow,
       f.eps, f.pe,coalesce(c.published_on,f.published_on) published_on,
       f.book_value_per_share, f.dividend_per_share,
       f.revenue_growth, f.operating_margin, f.net_margin, f.free_cash_flow_margin, f.price_book, f.dividend_yield
FROM company c FULL JOIN (SELECT * FROM financial_report WHERE instrument_id IS NOT NULL) f USING(instrument_id,fiscal_year,fiscal_period,source,currency_id);

CREATE OR REPLACE FUNCTION ensure_price_feed(asset varchar, provider_source varchar, denomination varchar)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    listing_key bigint;
    feed_key bigint;
    code text := CASE WHEN provider_source LIKE 'EODHD.%' THEN substr(provider_source,7) END;
BEGIN
    INSERT INTO market_listing(instrument_id, venue, symbol, currency_id)
    SELECT id, coalesce(substring(code from '[^.]+$'),'UNSPECIFIED'),
           coalesce(regexp_replace(code,'\.[^.]+$',''),id), resolve_currency(denomination) FROM instrument WHERE id=asset
    ON CONFLICT (instrument_id,venue,symbol,currency_id) DO UPDATE SET currency_id=excluded.currency_id
    RETURNING id INTO listing_key;
    INSERT INTO market_price_feed(listing_id,source) VALUES(listing_key,provider_source)
    ON CONFLICT(listing_id,source) DO UPDATE SET source=excluded.source RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;


-- Lookup of share classes by issuer in report queries and exports.
CREATE INDEX instrument_issuer_idx ON instrument(issuer_id) WHERE issuer_id IS NOT NULL;

-- The default portfolio must belong to its account. Registration inserts the
-- account first and completes the pair in the same transaction.
ALTER TABLE portfolio ADD UNIQUE (id,owner_id);
ALTER TABLE "user" DROP CONSTRAINT stockify_user_portfolio_id_fkey,
    ADD FOREIGN KEY (portfolio_id,id) REFERENCES portfolio(id,owner_id) DEFERRABLE INITIALLY DEFERRED;
