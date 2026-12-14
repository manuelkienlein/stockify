-- Account and API bookkeeping names. PostgreSQL reserves USER.
ALTER TABLE stockify_user RENAME TO "user";
ALTER TABLE stockify_session RENAME TO sessions;
ALTER TABLE eodhd_quota RENAME TO api_eodhd_quota;
ALTER TABLE financial_report_import RENAME TO api_report_sync;
ALTER TABLE instrument_sync RENAME TO api_eodhd_feed;

-- String-bodied SQL functions resolve table names at execution time.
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
    JOIN instrument_valuation a ON a.instrument_id=i.id AND a.as_of_date=r_from AND a.source=r_source
    JOIN instrument_valuation b ON b.instrument_id=i.id AND b.as_of_date=r_to AND b.source=a.source
    LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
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

-- Private historical candidates must never silently become shared quotes.
DO $$ BEGIN
    IF EXISTS (SELECT FROM legacy_manual_price WHERE reviewed_at IS NULL) THEN
        RAISE EXCEPTION 'Review outstanding private manual prices using the V11 admin screen before upgrading.';
    END IF;
END $$;
DROP TABLE legacy_manual_price;

ALTER TABLE import_batch ADD COLUMN original_csv bytea,
    ADD COLUMN pending_payload jsonb,
    ADD COLUMN status varchar(12) NOT NULL DEFAULT 'COMPLETED'
        CHECK (status IN ('UPLOADED','PENDING','COMPLETED')),
    ADD CHECK ((status='PENDING') = (pending_payload IS NOT NULL));
-- A historical pending record has no reliable link to a previous partial booking.
-- Preserve its UUID and all outstanding resolutions.
INSERT INTO import_batch(id,portfolio_id,source,filename,received_at,inserted_count,duplicate_count,conflict_count,pending_payload,status)
SELECT id,portfolio_id,payload->>'source',filename,received_at,0,0,0,payload,'PENDING' FROM pending_import;
ALTER TABLE pending_identifier DROP CONSTRAINT pending_identifier_import_id_fkey,
    ADD FOREIGN KEY (import_id) REFERENCES import_batch(id) ON DELETE CASCADE;
ALTER TABLE pending_identifier RENAME TO import_instrument_match;
ALTER TABLE broker_instrument_alias RENAME TO instrument_broker_alias;
DROP TABLE pending_import;

-- Natural keys keep catalog exports portable and preserve existing spellings.
CREATE TABLE currency (code varchar(3) PRIMARY KEY);
INSERT INTO currency(code)
SELECT currency FROM instrument WHERE currency IS NOT NULL
UNION SELECT base_currency FROM portfolio WHERE base_currency IS NOT NULL
UNION SELECT currency FROM ledger_entry WHERE currency IS NOT NULL
UNION SELECT currency FROM market_listing WHERE currency IS NOT NULL
UNION SELECT currency FROM financial_report WHERE currency IS NOT NULL;
ALTER TABLE instrument ADD FOREIGN KEY (currency) REFERENCES currency(code);
ALTER TABLE portfolio ADD FOREIGN KEY (base_currency) REFERENCES currency(code);
ALTER TABLE ledger_entry ADD FOREIGN KEY (currency) REFERENCES currency(code);
ALTER TABLE market_listing ADD FOREIGN KEY (currency) REFERENCES currency(code);
ALTER TABLE financial_report ADD FOREIGN KEY (currency) REFERENCES currency(code);
CREATE TABLE country (name varchar(80) PRIMARY KEY);
INSERT INTO country(name)
SELECT country FROM organization WHERE country IS NOT NULL
UNION SELECT country FROM instrument WHERE country IS NOT NULL;
ALTER TABLE organization ADD FOREIGN KEY (country) REFERENCES country(name);
ALTER TABLE instrument ADD FOREIGN KEY (country) REFERENCES country(name);
CREATE TABLE sector (name varchar(100) PRIMARY KEY);
INSERT INTO sector(name)
SELECT DISTINCT sector FROM instrument WHERE sector IS NOT NULL;
ALTER TABLE instrument ADD FOREIGN KEY (sector) REFERENCES sector(name);

CREATE FUNCTION register_instrument_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.currency IS NOT NULL AND NOT EXISTS (SELECT FROM currency WHERE code=NEW.currency) THEN
        INSERT INTO currency(code) VALUES (NEW.currency) ON CONFLICT DO NOTHING;
    END IF;
    IF NEW.country IS NOT NULL AND NOT EXISTS (SELECT FROM country WHERE name=NEW.country) THEN
        INSERT INTO country(name) VALUES (NEW.country) ON CONFLICT DO NOTHING;
    END IF;
    IF NEW.sector IS NOT NULL AND NOT EXISTS (SELECT FROM sector WHERE name=NEW.sector) THEN
        INSERT INTO sector(name) VALUES (NEW.sector) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF currency, country, sector ON instrument
FOR EACH ROW EXECUTE FUNCTION register_instrument_references();

CREATE FUNCTION register_portfolio_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.base_currency IS NOT NULL AND NOT EXISTS (SELECT FROM currency WHERE code=NEW.base_currency) THEN
        INSERT INTO currency(code) VALUES (NEW.base_currency) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF base_currency ON portfolio
FOR EACH ROW EXECUTE FUNCTION register_portfolio_references();

CREATE FUNCTION register_ledger_entry_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.currency IS NOT NULL AND NOT EXISTS (SELECT FROM currency WHERE code=NEW.currency) THEN
        INSERT INTO currency(code) VALUES (NEW.currency) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF currency ON ledger_entry
FOR EACH ROW EXECUTE FUNCTION register_ledger_entry_references();

CREATE FUNCTION register_market_listing_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.currency IS NOT NULL AND NOT EXISTS (SELECT FROM currency WHERE code=NEW.currency) THEN
        INSERT INTO currency(code) VALUES (NEW.currency) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF currency ON market_listing
FOR EACH ROW EXECUTE FUNCTION register_market_listing_references();

CREATE FUNCTION register_financial_report_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.currency IS NOT NULL AND NOT EXISTS (SELECT FROM currency WHERE code=NEW.currency) THEN
        INSERT INTO currency(code) VALUES (NEW.currency) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF currency ON financial_report
FOR EACH ROW EXECUTE FUNCTION register_financial_report_references();

CREATE FUNCTION register_organization_references() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.country IS NOT NULL AND NOT EXISTS (SELECT FROM country WHERE name=NEW.country) THEN
        INSERT INTO country(name) VALUES (NEW.country) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER register_references BEFORE INSERT OR UPDATE OF country ON organization
FOR EACH ROW EXECUTE FUNCTION register_organization_references();
