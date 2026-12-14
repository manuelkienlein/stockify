-- Source strings remain a transport format. Only an external series key depends on a provider.
CREATE TABLE data_provider (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    name text NOT NULL
);
INSERT INTO data_provider(code,name) VALUES ('SEC','SEC EDGAR'),('EODHD','EODHD'),('MANUAL','Manuell');
CREATE TABLE data_source (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider_id bigint NOT NULL REFERENCES data_provider,
    external_key varchar(64),
    UNIQUE NULLS NOT DISTINCT(provider_id,external_key)
);
CREATE VIEW source_catalog AS
SELECT s.id,p.code AS provider,s.external_key,
       (p.code || coalesce('.' || s.external_key,''))::varchar(64) AS source
FROM data_source s JOIN data_provider p ON p.id=s.provider_id;

CREATE FUNCTION resolve_source(raw varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE
    provider_code text := split_part(raw,'.',1);
    series text := CASE WHEN strpos(raw,'.')>0 THEN substr(raw,strpos(raw,'.')+1) END;
    provider_key bigint;
    result bigint;
BEGIN
    SELECT id INTO provider_key FROM data_provider WHERE code=provider_code;
    IF provider_key IS NULL THEN
        INSERT INTO data_provider(code,name) VALUES (provider_code,provider_code)
        ON CONFLICT(code) DO UPDATE SET code=excluded.code RETURNING id INTO provider_key;
    END IF;
    SELECT id INTO result FROM data_source WHERE provider_id=provider_key AND external_key IS NOT DISTINCT FROM series;
    IF result IS NULL THEN
        INSERT INTO data_source(provider_id,external_key) VALUES (provider_key,series)
        ON CONFLICT(provider_id,external_key) DO UPDATE SET external_key=excluded.external_key RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

-- Existing venue labels include vendor markets (e.g. US). Only verified MICs belong in mic.
CREATE TABLE exchange (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    mic varchar(4) UNIQUE CHECK (mic ~ '^[A-Z0-9]{4}$'),
    name text
);
CREATE FUNCTION resolve_exchange(label varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM exchange WHERE code=label;
    IF result IS NULL THEN
        INSERT INTO exchange(code) VALUES(label) ON CONFLICT(code) DO UPDATE SET code=excluded.code
        RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

LOCK TABLE market_listing,market_price_feed,instrument_valuation,api_report_sync IN ACCESS EXCLUSIVE MODE;
DROP VIEW instrument_catalog;
DROP VIEW instrument_price;
INSERT INTO exchange(code) SELECT DISTINCT venue FROM market_listing;
ALTER TABLE market_listing ADD COLUMN exchange_id bigint REFERENCES exchange;
UPDATE market_listing l SET exchange_id=e.id FROM exchange e WHERE l.venue=e.code;
ALTER TABLE market_listing DROP COLUMN venue, ALTER COLUMN exchange_id SET NOT NULL,
    ADD UNIQUE(instrument_id,exchange_id,symbol,currency_id);

SELECT resolve_source(source) FROM (
    SELECT source FROM market_price_feed UNION SELECT source FROM instrument_valuation
    UNION SELECT source FROM api_report_sync UNION SELECT source FROM financial_report
) legacy_sources;
ALTER TABLE market_price_feed ADD COLUMN source_id bigint REFERENCES data_source;
UPDATE market_price_feed f SET source_id=s.id FROM source_catalog s WHERE f.source=s.source;
ALTER TABLE market_price_feed DROP COLUMN source, ALTER COLUMN source_id SET NOT NULL,
    ADD UNIQUE(listing_id,source_id);
ALTER TABLE instrument_valuation ADD COLUMN source_id bigint REFERENCES data_source;
UPDATE instrument_valuation v SET source_id=s.id FROM source_catalog s WHERE v.source=s.source;
ALTER TABLE instrument_valuation DROP COLUMN source, ALTER COLUMN source_id SET NOT NULL;
ALTER TABLE instrument_valuation ADD PRIMARY KEY(instrument_id,source_id,as_of_date);
CREATE INDEX valuation_latest ON instrument_valuation(instrument_id,as_of_date DESC,source_id);
CREATE VIEW valuation_data AS SELECT v.instrument_id,v.as_of_date,s.source,v.pe_ttm
    FROM instrument_valuation v JOIN source_catalog s ON s.id=v.source_id;
ALTER TABLE api_report_sync ADD COLUMN source_id bigint REFERENCES data_source;
UPDATE api_report_sync r SET source_id=s.id FROM source_catalog s WHERE r.source=s.source;
ALTER TABLE api_report_sync DROP COLUMN source, ALTER COLUMN source_id SET NOT NULL;
ALTER TABLE api_report_sync ADD PRIMARY KEY(instrument_id,source_id);

CREATE OR REPLACE FUNCTION check_sync_feed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.feed_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
        JOIN source_catalog s ON s.id=f.source_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id AND s.provider='EODHD'
          AND s.external_key IS NOT NULL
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
    source_key bigint := resolve_source(provider_source);
    code text;
BEGIN
    SELECT external_key INTO code FROM source_catalog WHERE id=source_key AND provider='EODHD';
    INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
    VALUES(asset,resolve_exchange(coalesce(substring(code from '[^.]+$'),'UNSPECIFIED')),
           coalesce(regexp_replace(code,'\.[^.]+$',''),asset), resolve_currency(denomination))
    ON CONFLICT (instrument_id,exchange_id,symbol,currency_id) DO UPDATE SET currency_id=excluded.currency_id
    RETURNING id INTO listing_key;
    INSERT INTO market_price_feed(listing_id,source_id) VALUES(listing_key,source_key)
    ON CONFLICT(listing_id,source_id) DO UPDATE SET source_id=excluded.source_id RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;

CREATE VIEW instrument_price AS
SELECT l.instrument_id,c.code AS currency,s.source,p.*,
       CASE WHEN s.source='MANUAL' THEN 0 WHEN p.feed_id=cfg.feed_id THEN 1 ELSE 2 END AS priority
FROM market_price p JOIN market_price_feed f ON f.id=p.feed_id
JOIN market_listing l ON l.id=f.listing_id JOIN source_catalog s ON s.id=f.source_id
JOIN currency c ON c.id=l.currency_id LEFT JOIN api_eodhd_feed cfg ON cfg.instrument_id=l.instrument_id;

CREATE VIEW preferred_instrument_price AS
SELECT DISTINCT ON (instrument_id,currency,quote_date) * FROM instrument_price
ORDER BY instrument_id,currency,quote_date,priority,feed_id;

CREATE OR REPLACE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,denomination.code AS currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,q.close_price,q.quote_date,q.currency quote_currency,q.source quote_source
FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN country domicile ON domicile.id=i.country_id
LEFT JOIN industry branch ON branch.id=o.industry_id
LEFT JOIN sector parent ON parent.id=branch.sector_id
LEFT JOIN sector explicit_sector ON explicit_sector.id=i.sector_id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM valuation_data
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency,p.source FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) q ON true;

CREATE OR REPLACE FUNCTION stocks_with_falling_pe(r_owner uuid,r_portfolio varchar,r_from date,r_to date,r_source varchar,adjusted boolean DEFAULT false)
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
    JOIN valuation_data a ON a.instrument_id=i.id AND a.as_of_date=r_from AND a.source=r_source
    JOIN valuation_data b ON b.instrument_id=i.id AND b.as_of_date=r_to AND b.source=a.source
    JOIN LATERAL (
        SELECT x.feed_id,x.currency,
            CASE WHEN adjusted THEN x.adjusted_close ELSE x.close_price END first_close,
            CASE WHEN adjusted THEN y.adjusted_close ELSE y.close_price END last_close
        FROM instrument_price x JOIN market_price y ON y.feed_id=x.feed_id AND y.quote_date=r_to
        WHERE x.instrument_id=i.id AND x.quote_date=r_from
          AND (NOT adjusted OR (x.adjusted_close IS NOT NULL AND y.adjusted_close IS NOT NULL))
        ORDER BY x.priority,x.feed_id LIMIT 1
    ) quotes ON true
    WHERE r_from<r_to AND b.pe_ttm<a.pe_ttm AND quotes.last_close>quotes.first_close
$$;
