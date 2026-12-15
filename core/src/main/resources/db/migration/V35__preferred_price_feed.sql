-- A valuation preference is independent of provider credentials and collection jobs.
CREATE TABLE instrument_price_preference (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument ON DELETE CASCADE,
    feed_id bigint NOT NULL REFERENCES market_price_feed ON DELETE CASCADE
);

CREATE FUNCTION check_price_preference() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id
    ) THEN
        RAISE EXCEPTION 'Price feed must belong to this instrument' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_price_preference BEFORE INSERT OR UPDATE ON instrument_price_preference
    FOR EACH ROW EXECUTE FUNCTION check_price_preference();

-- Preserve the previous ranking once, including feeds with scheduling turned off.
INSERT INTO instrument_price_preference(instrument_id,feed_id)
SELECT instrument_id,feed_id FROM api_eodhd_feed WHERE feed_id IS NOT NULL;

CREATE OR REPLACE VIEW instrument_price AS
SELECT l.instrument_id,c.code AS currency,s.source,p.*,
       CASE WHEN s.source='MANUAL' THEN CASE WHEN p.feed_id=cfg.feed_id THEN -1 ELSE 0 END
            WHEN p.feed_id=cfg.feed_id THEN 1 ELSE 2 END AS priority
FROM market_price p JOIN market_price_feed f ON f.id=p.feed_id
JOIN market_listing l ON l.id=f.listing_id JOIN source_catalog s ON s.id=f.source_id
JOIN currency c ON c.id=l.currency_id LEFT JOIN instrument_price_preference cfg ON cfg.instrument_id=l.instrument_id;

-- A provider suffix such as .US does not identify a trading venue. Reuse an
-- existing mapping or an unambiguous imported series, never the valuation choice.
CREATE OR REPLACE FUNCTION ensure_price_feed(asset varchar, provider_source varchar, denomination varchar)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    listing_key bigint;
    feed_key bigint;
    source_key bigint := resolve_source(provider_source);
    currency_key bigint := resolve_currency(denomination);
    code text;
    matches bigint;
BEGIN
    SELECT external_key INTO code FROM source_catalog WHERE id=source_key AND provider='EODHD';
    IF code IS NOT NULL THEN
        SELECT count(*),coalesce(max(cfg.feed_id),CASE WHEN count(*)=1 THEN min(f.id) END)
        INTO matches,feed_key
        FROM market_listing l JOIN market_price_feed f ON f.listing_id=l.id
        LEFT JOIN api_eodhd_feed cfg ON cfg.instrument_id=l.instrument_id AND cfg.feed_id=f.id
        WHERE l.instrument_id=asset AND l.currency_id=currency_key AND f.source_id=source_key;
        IF feed_key IS NOT NULL THEN RETURN feed_key; END IF;
        IF matches>1 THEN
            RAISE EXCEPTION 'Ambiguous provider listing' USING ERRCODE='21000';
        END IF;
    END IF;
    INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
    VALUES(asset,resolve_exchange('UNSPECIFIED'),coalesce(regexp_replace(code,'\.[^.]+$',''),asset),currency_key)
    ON CONFLICT (instrument_id,exchange_id,symbol,currency_id) DO UPDATE SET currency_id=excluded.currency_id
    RETURNING id INTO listing_key;
    INSERT INTO market_price_feed(listing_id,source_id) VALUES(listing_key,source_key)
    ON CONFLICT(listing_id,source_id) DO UPDATE SET source_id=excluded.source_id RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;
