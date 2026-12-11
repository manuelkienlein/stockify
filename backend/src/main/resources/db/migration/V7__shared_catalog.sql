CREATE TABLE industry (
    name varchar(100) PRIMARY KEY CHECK (btrim(name) <> '')
);
CREATE TABLE organization (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name varchar(200) NOT NULL UNIQUE CHECK (btrim(name) <> ''),
    industry_name varchar(100) REFERENCES industry(name),
    description text,
    country varchar(80)
);
ALTER TABLE instrument
    ADD COLUMN issuer_id bigint REFERENCES organization,
    ADD COLUMN description text,
    DROP CONSTRAINT instrument_kind_check,
    ADD CHECK (kind IN ('STOCK','ETF','BOND_ETF','FUND','CRYPTO','ETC'));
CREATE TABLE fund_profile (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument,
    benchmark varchar(200),
    expense_ratio_pct numeric(8,5) CHECK (expense_ratio_pct BETWEEN 0 AND 100),
    distribution varchar(24) CHECK (distribution IN ('ACCUMULATING','DISTRIBUTING')),
    replication varchar(100)
);
CREATE TABLE instrument_valuation (
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    as_of_date date NOT NULL,
    source varchar(64) NOT NULL,
    pe_ttm numeric(38,18) NOT NULL CHECK (pe_ttm > 0),
    PRIMARY KEY (instrument_id, source, as_of_date)
);
CREATE TABLE listing (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    venue varchar(64) NOT NULL,
    symbol varchar(96) NOT NULL,
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    UNIQUE (instrument_id, venue, symbol, currency)
);
CREATE TABLE price_feed (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES listing,
    source varchar(64) NOT NULL,
    UNIQUE (listing_id, source)
);
-- One scheduled EODHD listing per instrument. Other listings and older feeds retain their history.
CREATE TABLE instrument_sync (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument,
    feed_id bigint REFERENCES price_feed,
    enabled boolean NOT NULL,
    fundamentals boolean NOT NULL,
    CHECK (feed_id IS NOT NULL OR (NOT enabled AND NOT fundamentals))
);
CREATE FUNCTION check_sync_feed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.feed_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM price_feed f JOIN listing l ON l.id=f.listing_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id AND f.source LIKE 'EODHD.%'
    ) THEN
        RAISE EXCEPTION 'Sync feed must belong to this instrument and provider' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER sync_feed_instrument BEFORE INSERT OR UPDATE ON instrument_sync
FOR EACH ROW EXECUTE FUNCTION check_sync_feed();
-- Existing private observations stay available for explicit review, including competing values.
CREATE TABLE legacy_manual_price AS SELECT * FROM market_price WHERE source = 'MANUAL';
ALTER TABLE legacy_manual_price ADD COLUMN review_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ADD COLUMN reviewed_at timestamptz;
DELETE FROM market_price WHERE source = 'MANUAL';
CREATE FUNCTION ensure_price_feed(asset varchar, provider_source varchar, denomination varchar)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    listing_key bigint;
    feed_key bigint;
    code text := CASE WHEN provider_source LIKE 'EODHD.%' THEN substr(provider_source,7) END;
BEGIN
    INSERT INTO listing(instrument_id, venue, symbol, currency)
    SELECT id, coalesce(substring(code from '[^.]+$'),'UNSPECIFIED'),
           coalesce(regexp_replace(code,'\.[^.]+$',''),id), denomination FROM instrument WHERE id=asset
    ON CONFLICT (instrument_id,venue,symbol,currency) DO UPDATE SET currency=excluded.currency
    RETURNING id INTO listing_key;
    INSERT INTO price_feed(listing_id,source) VALUES(listing_key,provider_source)
    ON CONFLICT(listing_id,source) DO UPDATE SET source=excluded.source RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;
ALTER TABLE market_price ADD COLUMN feed_id bigint REFERENCES price_feed;
WITH feeds AS MATERIALIZED (
    SELECT k.*, ensure_price_feed(instrument_id,source,currency) AS id
    FROM (SELECT DISTINCT instrument_id,source,currency FROM market_price) k
)
UPDATE market_price p SET feed_id=f.id FROM feeds f
WHERE (p.instrument_id,p.source,p.currency)=(f.instrument_id,f.source,f.currency);
ALTER TABLE market_price DROP COLUMN owner_id, DROP COLUMN instrument_id,
    DROP COLUMN currency, DROP COLUMN source, ALTER COLUMN feed_id SET NOT NULL,
    ADD PRIMARY KEY(feed_id, quote_date);
ALTER TABLE market_price ADD COLUMN adjusted_close numeric(38,18) CHECK (adjusted_close>0);
CREATE VIEW instrument_price AS
SELECT l.instrument_id,l.currency,f.source,p.* FROM market_price p
JOIN price_feed f ON f.id=p.feed_id JOIN listing l ON l.id=f.listing_id;
CREATE TABLE broker_instrument_alias (
    source varchar(20) NOT NULL,
    broker_id varchar(96) NOT NULL,
    broker_name varchar(200) NOT NULL,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    PRIMARY KEY (source,broker_id,broker_name)
);
CREATE TABLE pending_import (
    id uuid PRIMARY KEY,
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio,
    filename varchar(255) NOT NULL,
    payload jsonb NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(portfolio_id,id)
);
CREATE INDEX pending_import_portfolio ON pending_import(portfolio_id);
CREATE TABLE pending_identifier (
    import_id uuid REFERENCES pending_import ON DELETE CASCADE,
    broker_id varchar(96) NOT NULL,
    isin varchar(12),
    name varchar(200) NOT NULL,
    PRIMARY KEY(import_id,broker_id)
);
CREATE UNIQUE INDEX pending_import_identical ON pending_import(portfolio_id,md5(payload::text));
CREATE TABLE company_financials (
    organization_id bigint NOT NULL REFERENCES organization,
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period varchar(2) NOT NULL CHECK (fiscal_period IN ('FY','Q1','Q2','Q3','Q4')),
    period_end date NOT NULL,
    published_on date CHECK (published_on >= period_end),
    source varchar(64) NOT NULL,
    currency varchar(3) NOT NULL,
    revenue numeric(38,18) CHECK (revenue >= 0),
    operating_income numeric(38,18),
    net_income numeric(38,18),
    total_assets numeric(38,18) CHECK (total_assets >= 0),
    free_cash_flow numeric(38,18),
    PRIMARY KEY (organization_id,fiscal_year,fiscal_period,source,currency)
);
ALTER TABLE instrument_fundamentals ADD COLUMN published_on date CHECK (published_on >= period_end);
-- When an admin identifies the issuer of a legacy stock, its company figures become shared.
CREATE FUNCTION adopt_company_reports() RETURNS trigger LANGUAGE plpgsql AS $$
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
    DELETE FROM instrument_fundamentals WHERE instrument_id=NEW.id AND eps IS NULL AND pe IS NULL;
    UPDATE instrument_fundamentals SET revenue=NULL,operating_income=NULL,net_income=NULL,total_assets=NULL,free_cash_flow=NULL
        WHERE instrument_id=NEW.id;
    RETURN NEW;
END $$;
CREATE TRIGGER adopt_legacy_reports AFTER UPDATE OF issuer_id ON instrument FOR EACH ROW
WHEN (OLD.issuer_id IS NULL AND NEW.issuer_id IS NOT NULL AND NEW.kind='STOCK')
EXECUTE FUNCTION adopt_company_reports();
CREATE VIEW reported_fundamentals AS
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
       f.eps, f.pe,coalesce(c.published_on,f.published_on) published_on
FROM company c FULL JOIN instrument_fundamentals f USING(instrument_id,fiscal_year,fiscal_period,source,currency);
ALTER TABLE pending_identifier ADD COLUMN resolved_id varchar(96) REFERENCES instrument;

CREATE INDEX valuation_latest ON instrument_valuation(instrument_id,as_of_date DESC,source);
CREATE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,i.currency,coalesce(o.industry_name,i.sector) sector,
       i.country,i.created_at,i.description,v.pe_ttm,q.close_price,q.quote_date,q.currency quote_currency
FROM instrument i LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN instrument_sync s ON s.instrument_id=i.id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM instrument_valuation
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,(p.source='MANUAL') DESC,(p.feed_id=s.feed_id) DESC NULLS LAST,p.feed_id LIMIT 1
) q ON true;

-- Compares the same feed and trailing P/E source on both exact observation dates.
CREATE FUNCTION stocks_with_falling_pe(r_owner uuid,r_portfolio varchar,r_from date,r_to date,r_source varchar,adjusted boolean DEFAULT false)
RETURNS TABLE(instrument_id varchar,feed_id bigint,currency varchar,pe_before numeric,pe_after numeric,close_before numeric,close_after numeric)
LANGUAGE sql STABLE AS $$
    WITH holdings AS (
        SELECT e.instrument_id FROM ledger_entry e JOIN portfolio p ON p.id=e.portfolio_id
        WHERE p.owner_id=r_owner AND p.id=r_portfolio AND e.booking_date<=r_to AND e.voided_at IS NULL
          AND e.type IN ('BUY','SELL','SPLIT')
        GROUP BY e.instrument_id HAVING sum(CASE e.type WHEN 'SELL' THEN -e.quantity ELSE e.quantity END)>0
    )
    SELECT i.id,quotes.feed_id,quotes.currency,a.pe_ttm,b.pe_ttm,quotes.first_close,quotes.last_close
    FROM holdings h JOIN instrument i ON i.id=h.instrument_id AND i.kind='STOCK'
    JOIN instrument_valuation a ON a.instrument_id=i.id AND a.as_of_date=r_from AND a.source=r_source
    JOIN instrument_valuation b ON b.instrument_id=i.id AND b.as_of_date=r_to AND b.source=a.source
    LEFT JOIN instrument_sync s ON s.instrument_id=i.id
    JOIN LATERAL (
        SELECT x.feed_id,x.currency,
            CASE WHEN adjusted THEN x.adjusted_close ELSE x.close_price END first_close,
            CASE WHEN adjusted THEN y.adjusted_close ELSE y.close_price END last_close
        FROM instrument_price x JOIN market_price y ON y.feed_id=x.feed_id AND y.quote_date=r_to
        WHERE x.instrument_id=i.id AND x.quote_date=r_from
          AND (NOT adjusted OR (x.adjusted_close IS NOT NULL AND y.adjusted_close IS NOT NULL))
        ORDER BY (x.feed_id=s.feed_id) DESC NULLS LAST,(x.source='MANUAL') DESC,x.feed_id LIMIT 1
    ) quotes ON true
    WHERE r_from<r_to AND b.pe_ttm<a.pe_ttm AND quotes.last_close>quotes.first_close
$$;

CREATE FUNCTION enforce_instrument_kind() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM instrument WHERE id=NEW.instrument_id AND kind=ANY(TG_ARGV)) THEN
        RAISE EXCEPTION 'Instrument type incompatible with %', TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER fund_profile_kind BEFORE INSERT OR UPDATE ON fund_profile
FOR EACH ROW EXECUTE FUNCTION enforce_instrument_kind('FUND','ETF','BOND_ETF');
CREATE TRIGGER valuation_kind BEFORE INSERT OR UPDATE ON instrument_valuation
FOR EACH ROW EXECUTE FUNCTION enforce_instrument_kind('STOCK');

CREATE FUNCTION check_catalog_reclassification() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.kind NOT IN ('FUND','ETF','BOND_ETF') AND EXISTS (
        SELECT 1 FROM fund_profile WHERE instrument_id=NEW.id
        AND num_nonnulls(benchmark,expense_ratio_pct,distribution,replication)>0
    ) THEN
        RAISE EXCEPTION 'Existing fund profile requires a fund type' USING ERRCODE='23514';
    END IF;
    IF NEW.kind NOT IN ('FUND','ETF','BOND_ETF') THEN
        DELETE FROM fund_profile WHERE instrument_id=NEW.id;
    END IF;
    IF NEW.kind <> 'STOCK' AND EXISTS (SELECT 1 FROM instrument_valuation WHERE instrument_id=NEW.id) THEN
        RAISE EXCEPTION 'Historical P/E observations require a stock' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER instrument_reclassification BEFORE UPDATE OF kind ON instrument
FOR EACH ROW WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION check_catalog_reclassification();
