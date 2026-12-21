-- Create the Core schema from scratch without changing the connected database.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL plpgsql.check_asserts=on;
CREATE SCHEMA stockify_core_init_test;
SET LOCAL search_path TO stockify_core_init_test;
\ir ../../core/src/main/resources/db/migration/V1__init.sql

DO $$
BEGIN
    ASSERT NOT EXISTS (SELECT FROM "user");
    ASSERT NOT EXISTS (SELECT FROM portfolio);
    ASSERT (SELECT count(*)=166 FROM currency);
    ASSERT (SELECT count(*)=249 FROM country);
    ASSERT (SELECT count(*)=12 FROM sector);
    ASSERT (SELECT count(*)=11 FROM industry);
    ASSERT (SELECT count(*)=3 FROM data_provider);
    ASSERT EXISTS (SELECT FROM api_provider_usage WHERE provider='EODHD' AND credits_used=0);
    ASSERT (SELECT split_product(n) = 6 FROM (VALUES (2), (3)) t(n));
    BEGIN
        PERFORM resolve_currency('QQQ');
        RAISE EXCEPTION 'Unknown currency accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        PERFORM resolve_country('Unverified country');
        RAISE EXCEPTION 'Unknown country accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    ASSERT resolve_country('USA')=resolve_country('US');
    ASSERT resolve_currency('GBX') IS NOT NULL;
    ASSERT (SELECT name='Zyklischer Konsum' FROM sector WHERE code='CONSUMER_DISCRETIONARY');
    ASSERT (SELECT name='Nichtzyklischer Konsum' FROM sector WHERE code='CONSUMER_STAPLES');
END $$;

-- Registration inserts the account and its first portfolio in one transaction.
INSERT INTO "user" (id,email,password_hash,role,portfolio_id) VALUES
    ('00000000-0000-0000-0000-000000000001','one@example.test','unused','ADMIN','book-one'),
    ('00000000-0000-0000-0000-000000000002','two@example.test','unused','USER','book-two');
INSERT INTO portfolio (id,name,owner_id,base_currency_id)
SELECT portfolio_id, email, id, resolve_currency('EUR') FROM "user";
SET CONSTRAINTS ALL IMMEDIATE;
DO $$
BEGIN
    BEGIN
        UPDATE "user" SET portfolio_id='book-two' WHERE portfolio_id='book-one';
        RAISE EXCEPTION 'Another account owns the default portfolio';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    INSERT INTO access_token(id, user_id, name, token_hash, expires_at) VALUES
        (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Unlimited',
         decode(repeat('44', 32), 'hex'), now() + CAST(NULL AS interval)),
        (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Omitted',
         decode(repeat('55', 32), 'hex'), DEFAULT);
    ASSERT (SELECT expires_at IS NULL FROM access_token WHERE name='Unlimited');
    ASSERT (SELECT expires_at = now() + interval '30 days' FROM access_token WHERE name='Omitted');
END $$;

-- Share classes have their own EPS but share the issuer's financial figures.
DO $$
DECLARE
    org bigint;
    changes bigint;
BEGIN
    INSERT INTO organization(name) VALUES ('Example AG') RETURNING id INTO org;
    INSERT INTO organization_identifier(organization_id,scheme,identifier) VALUES (org,'SEC_CIK','0000000123');
    ASSERT find_organization(NULL,'Alternative issuer name','0000000123')=org;
    INSERT INTO instrument(id,name,symbol,kind,currency_id,issuer_id) VALUES
        ('example','Example','EX','STOCK',resolve_currency('EUR'),org),
        ('second-class','Example B','EXB','STOCK',resolve_currency('EUR'),org);
    ASSERT record_report('example',NULL,2024,'FY','2024-12-31',NULL,'SEC.0000000123','EUR',
        '{"eps":2,"revenue":100}','PROVIDER');
    ASSERT record_report('second-class',NULL,2024,'FY','2024-12-31',NULL,'SEC.0000000123','EUR',
        '{"eps":4}','PROVIDER');
    UPDATE organization SET name='Renamed' WHERE id=org;
    BEGIN
        UPDATE instrument SET issuer_id=NULL WHERE id='example';
        RAISE EXCEPTION 'Class lost its report owner' USING ERRCODE='23514';
    EXCEPTION WHEN SQLSTATE 'P0001' THEN NULL;
    END;
    BEGIN
        INSERT INTO organization_identifier(organization_id,scheme,identifier) VALUES (org,'SEC_CIK','0000000987');
        RAISE EXCEPTION 'Multiple CIKs accepted for one issuer';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    ASSERT record_report('example',NULL,2024,'FY','2024-12-31',NULL,'SEC.0000000123','EUR','{"eps":3}','MANUAL');
    ASSERT (SELECT eps=3 AND revenue=100 AND corrected FROM reported_fundamentals WHERE instrument_id='example' AND fiscal_year=2024);
    ASSERT (SELECT eps=4 AND revenue=100 AND NOT corrected FROM reported_fundamentals WHERE instrument_id='second-class');
    SELECT count(*) INTO changes FROM report_revision;
    ASSERT NOT record_report('example',NULL,2024,'FY','2024-12-31',NULL,'SEC.0000000123','EUR','{"eps":3}','MANUAL');
    ASSERT (SELECT count(*)=changes FROM report_revision);
    ASSERT record_report('example',NULL,2024,'FY','2024-12-31','2025-03-01','SEC.0000000123','EUR',
        '{"eps":5,"revenue":120}','PROVIDER',NULL,'doc-A');
    ASSERT (SELECT eps=3 AND revenue=120 FROM reported_fundamentals WHERE instrument_id='example' AND fiscal_year=2024);
    ASSERT (SELECT eps=4 AND revenue=120 FROM reported_fundamentals WHERE instrument_id='second-class');
    ASSERT NOT record_report('example',NULL,2024,'FY','2024-12-31','2025-03-01','SEC.0000000123','EUR',
        '{"eps":5,"revenue":120}','PROVIDER',NULL,'doc-A');
    ASSERT (SELECT count(*)=changes+2 FROM report_revision);
    ASSERT record_report('example',NULL,2024,'FY','2024-12-31',NULL,'SEC.0000000123','EUR','{"eps":5}','MANUAL');
    ASSERT (SELECT eps=5 AND NOT corrected FROM reported_fundamentals WHERE instrument_id='example' AND fiscal_year=2024);
    BEGIN
        PERFORM record_report('example',NULL,2024,'FY','2024-09-30',NULL,'SEC.0000000123','EUR','{"eps":9}','MANUAL');
        RAISE EXCEPTION 'Conflicting dates accepted' USING ERRCODE='23514';
    EXCEPTION WHEN SQLSTATE 'P0001' THEN NULL;
    END;
    BEGIN
        DELETE FROM report_revision;
        RAISE EXCEPTION 'History deletion accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO instrument(id,name,symbol,kind,currency_id) VALUES('late','Late','L','STOCK',resolve_currency('EUR'));
    ASSERT record_report('late',NULL,2022,'FY','2022-12-31',NULL,'MANUAL','EUR','{"eps":1,"revenue":8}','MANUAL');
    UPDATE instrument SET issuer_id=org WHERE id='late';
    ASSERT (SELECT count(*)=3 AND sum(eps)=1 FROM reported_fundamentals WHERE fiscal_year=2022 AND revenue=8);

    -- Time travel includes neither future filings nor corrections received later.
    ASSERT record_report('example',NULL,2020,'FY','2020-12-31','2021-02-01','SEC.0000000123','EUR',
        '{"eps":1,"period_start":"2020-01-01"}','PROVIDER',NULL,'doc-A','2021-02-04 12:00Z');
    ASSERT record_report('example',NULL,2020,'FY','2020-12-31',NULL,'SEC.0000000123','EUR',
        '{"eps":2}','MANUAL','00000000-0000-0000-0000-000000000001',NULL,'2021-03-01 12:00Z');
    ASSERT NOT EXISTS (SELECT FROM report_values_at('2021-02-03 00:00Z') h JOIN report_period p ON p.id=h.period_id
        WHERE p.fiscal_year=2020);
    ASSERT (SELECT h.metrics->>'eps' IS NOT NULL AND (h.metrics->>'eps')::numeric=1 AND NOT corrected
        FROM report_values_at('2021-02-05 00:00Z') h JOIN report_period p ON p.id=h.period_id
        WHERE p.fiscal_year=2020 AND p.period_start='2020-01-01');
    ASSERT (SELECT eps=2 AND corrected FROM reported_fundamentals WHERE fiscal_year=2020 AND instrument_id='example');
    SELECT share_revision INTO STRICT changes FROM reported_fundamentals WHERE fiscal_year=2020 AND instrument_id='example';
    ASSERT record_report('example',NULL,2020,'FY','2020-12-31',NULL,'SEC.0000000123','EUR',
        '{"reset":"share"}','MANUAL',NULL,NULL,NULL,changes);
    ASSERT (SELECT eps=1 AND NOT corrected FROM reported_fundamentals WHERE fiscal_year=2020 AND instrument_id='example');
    BEGIN
        PERFORM record_report('example',NULL,2020,'FY','2020-12-31',NULL,'SEC.0000000123','EUR',
            '{"eps":9}','MANUAL',NULL,NULL,NULL,changes);
        RAISE EXCEPTION 'Stale revision accepted' USING ERRCODE='23514';
    EXCEPTION WHEN SQLSTATE 'P0001' THEN NULL;
    END;
END $$;

-- An imported booking must match the upload source and must not be booked twice.
DO $$
DECLARE
    uploaded uuid := gen_random_uuid();
BEGIN
    INSERT INTO import_batch(id,portfolio_id,source,filename,inserted_count,duplicate_count,conflict_count)
        VALUES(uploaded,'book-one','CSV','test.csv',0,0,0);
    BEGIN
        INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source,import_batch_id,external_reference)
        VALUES(gen_random_uuid(),'book-one','2024-01-01','DEPOSIT',1,0,resolve_currency('EUR'),'TRADE_REPUBLIC',uploaded,'tr:wrong');
        RAISE EXCEPTION 'Wrong upload source accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source,import_batch_id,external_reference)
    VALUES(gen_random_uuid(),'book-one','2024-01-01','DEPOSIT',1,0,resolve_currency('EUR'),'CSV',uploaded,'tr:roundtrip');
    uploaded:=gen_random_uuid();
    INSERT INTO import_batch(id,portfolio_id,source,filename,inserted_count,duplicate_count,conflict_count)
        VALUES(uploaded,'book-one','TRADE_REPUBLIC','test.csv',0,0,0);
    BEGIN
        INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source,import_batch_id,external_reference)
        VALUES(gen_random_uuid(),'book-one','2024-01-01','DEPOSIT',1,0,resolve_currency('EUR'),'TRADE_REPUBLIC',uploaded,'tr:roundtrip');
        RAISE EXCEPTION 'Duplicate broker reference accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
END $$;

-- Only one synchronization can be active, even across sources.
DO $$
DECLARE
    first_run uuid := gen_random_uuid();
    second_run uuid := gen_random_uuid();
BEGIN
    INSERT INTO market_sync_run(id, mode, scheduled, sync_source) VALUES (first_run, 'PRICES', true, 'DIRECT');
    INSERT INTO market_sync_item(run_id, position, instrument_id, mapping_hash)
    VALUES (first_run, 0, 'example', repeat('a',64)), (first_run, 1, 'second-class', repeat('b',64));
    INSERT INTO market_sync_run(id, mode, scheduled, sync_source) VALUES (second_run, 'SEC_REPORTS', false, 'MARKET_DATA')
        ON CONFLICT (state) WHERE state = 'RUNNING' DO NOTHING;
    ASSERT NOT FOUND;
    UPDATE market_sync_item SET state = 'SAVED', saved = 1 WHERE run_id = first_run AND position = 0;
    UPDATE market_sync_run SET state = 'STOPPED', finished_at = now(), stop_reason = 'Test' WHERE id = first_run;
    INSERT INTO market_sync_run(id, mode, scheduled, sync_source) VALUES (second_run, 'SEC_REPORTS', false, 'MARKET_DATA');
    ASSERT (SELECT count(*) = 1 FROM market_sync_item WHERE run_id = first_run AND state IS NULL);
    ASSERT (SELECT count(*) = 2 FROM market_sync_run);
END $$;

-- Collection settings are independent of the preferred price series.
INSERT INTO api_eodhd_feed(instrument_id,feed_id,enabled,fundamentals)
VALUES ('example',ensure_price_feed('example','EODHD.EX.F','EUR'),false,false);
INSERT INTO instrument_price_preference(instrument_id,feed_id)
SELECT instrument_id,feed_id FROM api_eodhd_feed;
DO $$
DECLARE
    original bigint;
    alternative bigint;
    imported bigint;
BEGIN
    SELECT feed_id INTO STRICT original FROM api_eodhd_feed WHERE instrument_id='example';
    ASSERT (SELECT feed_id=original FROM instrument_price_preference WHERE instrument_id='example');
    alternative := ensure_price_feed('example','EODHD.EX.XETRA','EUR');
    ASSERT alternative<>original;
    UPDATE api_eodhd_feed SET feed_id=alternative WHERE instrument_id='example';
    ASSERT (SELECT feed_id=original FROM instrument_price_preference WHERE instrument_id='example');
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (original,'2024-01-11',200),(alternative,'2024-01-11',210);
    ASSERT (SELECT close_price=200 FROM instrument_catalog WHERE id='example');
    UPDATE instrument_price_preference SET feed_id=alternative WHERE instrument_id='example';
    ASSERT (SELECT close_price=210 FROM preferred_instrument_price WHERE instrument_id='example' AND quote_date='2024-01-11');
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (ensure_price_feed('example','MANUAL','EUR'),'2024-01-11',215),(original,'2024-01-12',220);
    ASSERT (SELECT close_price=215 FROM preferred_instrument_price WHERE instrument_id='example' AND quote_date='2024-01-11');
    ASSERT (SELECT close_price=220 FROM instrument_catalog WHERE id='example');
    BEGIN
        INSERT INTO instrument_price_preference VALUES ('second-class',original);
        RAISE EXCEPTION 'A feed from another instrument was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO instrument(id,symbol,name,kind,currency_id,isin)
    VALUES ('imported','AMZN','Amazon.com Inc.','STOCK',resolve_currency('USD'),'US0231351067');
    INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
    VALUES ('imported',resolve_exchange('XNAS'),'AMZN',resolve_currency('USD'));
    INSERT INTO market_price_feed(listing_id,source_id)
    SELECT id,resolve_source('EODHD.AMZN.US') FROM market_listing WHERE instrument_id='imported'
    RETURNING id INTO imported;
    ASSERT ensure_price_feed('imported','EODHD.AMZN.US','USD')=imported;
    ASSERT (SELECT count(*)=1 FROM market_listing WHERE instrument_id='imported');
    ASSERT NOT EXISTS (SELECT FROM instrument_price_preference WHERE instrument_id='imported');
    INSERT INTO instrument_price_preference VALUES ('imported', imported);
    DELETE FROM market_price_feed WHERE id=imported;
    ASSERT NOT EXISTS (SELECT FROM instrument_price_preference WHERE instrument_id='imported');
END $$;

-- Direct, inverse and cross rates and the currency of a ledger settlement.
DO $$
DECLARE
    owner_uuid uuid := '00000000-0000-0000-0000-000000000001';
    usd bigint := resolve_currency('USD');
    eur bigint := resolve_currency('EUR');
    chf bigint := resolve_currency('CHF');
    manual bigint := resolve_source('MANUAL');
BEGIN
    ASSERT NOT EXISTS (SELECT FROM fx_conversion('USD','EUR','1900-01-01'));
    INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,source_id,rate,recorded_by) VALUES
        (usd,eur,'2030-01-01',manual,0.8,owner_uuid),
        (chf,eur,'2030-01-02',manual,1.2,owner_uuid),
        (chf,usd,'2030-01-03',manual,1.4,owner_uuid);
    ASSERT (SELECT rate=1.25 FROM fx_conversion('EUR','USD','2030-01-01'));
    ASSERT (SELECT rate=1.5 AND rate_date=DATE '2030-01-01' FROM fx_conversion('CHF','USD','2030-01-02'));
    ASSERT (SELECT rate=1.4 FROM fx_conversion('CHF','USD','2030-01-03'));
    INSERT INTO portfolio(id,name,base_currency_id,owner_id) VALUES('usd-test','USD',usd,owner_uuid);
    INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source)
        VALUES(gen_random_uuid(),'usd-test','2030-01-01','DEPOSIT',1,0,usd,'MANUAL');
    BEGIN
        INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source)
            VALUES(gen_random_uuid(),'usd-test','2030-01-02','DEPOSIT',1,0,eur,'MANUAL');
        RAISE EXCEPTION 'Accepted a mismatched settlement currency';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,source_id,rate,recorded_by)
            VALUES (eur,usd,'2030-01-01',resolve_source('MANUAL'),1.2,owner_uuid);
        RAISE EXCEPTION 'Accepted a conflicting inverse pair';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,source_id,rate,recorded_by)
        VALUES (eur,usd,'2030-01-01',resolve_source('ECB'),1.2,owner_uuid);
    ASSERT (SELECT rate=0.8 FROM fx_conversion('USD','EUR','2030-01-01'));
    ASSERT (SELECT rate=1.25 FROM fx_conversion('EUR','USD','2030-01-01'));
END $$;

INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,unit_price,currency_id,source)
VALUES (gen_random_uuid(),'book-one','example','2024-01-02','BUY',10,0,1,10,resolve_currency('EUR'),'MANUAL'),
       (gen_random_uuid(),'book-one','example','2024-01-04','SPLIT',0,0,1,NULL,resolve_currency('EUR'),'MANUAL');
INSERT INTO instrument_valuation(instrument_id,as_of_date,pe_ttm,source_id) VALUES
    ('example','2024-01-02',20,resolve_source('MANUAL')),
    ('example','2024-01-03',18,resolve_source('MANUAL'));
INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
    (ensure_price_feed('example','EODHD.EX.XETRA','EUR'),'2024-01-02',10),
    (ensure_price_feed('example','EODHD.EX.XETRA','EUR'),'2024-01-03',12);

DO $$
BEGIN
    ASSERT (SELECT close_price=215 AND source='MANUAL'
        FROM portfolio_prices('book-one','2024-01-11','2024-01-12') WHERE instrument_id='example');
    ASSERT (SELECT count(*)=2 AND sum(close_price)=435
        FROM portfolio_prices('book-one','2024-01-12','2024-01-12','2024-01-11') WHERE instrument_id='example');
    ASSERT NOT EXISTS (SELECT FROM portfolio_prices('book-one','2024-01-12','2020-01-01'));
    -- A newer quote without FX must not hide an older usable quote from a different feed.
    INSERT INTO market_price(feed_id,quote_date,close_price)
        VALUES(ensure_price_feed('example','MANUAL','CHF'),'2024-01-13',111);
    ASSERT (SELECT close_price=220 FROM portfolio_prices('book-one','2024-01-13','2024-01-13')
        WHERE instrument_id='example');
END $$;

-- Automatic splits and the broker booking that replaces a calculated event.
DO $$
BEGIN
    INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id)
    VALUES ('example','2025-03-03',3,2,resolve_source('EODHD')),
           ('example','2025-03-04',1,5,resolve_source('EODHD'));
    ASSERT (SELECT 30 * split_product(old_units) / split_product(new_units) = 100
            FROM corporate_action WHERE instrument_id='example' AND recorded_by IS NULL);
    ASSERT (SELECT split_product(new_units) = 1 FROM corporate_action WHERE false);
    ASSERT split_adjusted_price('example','2025-03-02',30)=100;
    ASSERT split_adjusted_price('example','2025-03-03',20)=100;
    ASSERT split_adjusted_price('example','2025-03-04',100)=100;
    ASSERT (SELECT sum(quantity)=0.6 AND count(*) FILTER (WHERE id IS NULL)=2
            FROM portfolio_events('book-one','2025-03-04') WHERE instrument_id='example');
    ASSERT (SELECT count(*)=0 FROM portfolio_events('book-two','2025-03-04') WHERE id IS NULL);
    ASSERT (SELECT state='AVAILABLE' AND before_units=2 AND after_units=3 FROM portfolio_splits('book-one')
            WHERE ex_date='2025-03-03');
    ASSERT (SELECT state='WAITING' AND before_units=3 AND after_units=0.6 FROM portfolio_splits('book-one')
            WHERE ex_date='2025-03-04');
    INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,currency_id,source)
    VALUES (gen_random_uuid(),'book-one','example','2025-03-03','SPLIT',0,0,1,resolve_currency('EUR'),'MANUAL');
    ASSERT (SELECT sum(quantity)=0.6 AND count(*) FILTER (WHERE id IS NULL)=1
            FROM portfolio_events('book-one','2025-03-04') WHERE instrument_id='example');
    ASSERT (SELECT state='BOOKED' AND after_units=3 FROM portfolio_splits('book-one') WHERE ex_date='2025-03-03');
    ASSERT (SELECT state='AVAILABLE' AND before_units=3 AND after_units=0.6 FROM portfolio_splits('book-one')
            WHERE ex_date='2025-03-04');
    ASSERT NOT EXISTS (SELECT FROM ledger_entry l JOIN corporate_action a ON l.corporate_action_id=a.id
                       WHERE a.recorded_by IS NULL);
    -- A later action must not change the price comparison or the number of shares on a past date.
    ASSERT (SELECT count(*)=1 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001',
            'book-one','2024-01-02','2024-01-03','MANUAL') WHERE close_after>close_before);
    ASSERT (SELECT sum(quantity)=1 FROM portfolio_events('book-one','2024-01-03') WHERE instrument_id='example');
    -- A buyer on the ex-date already acquires the new units.
    INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,unit_price,currency_id,source)
    VALUES (gen_random_uuid(),'book-one','example','2025-03-04','BUY',100,0,1,100,resolve_currency('EUR'),'MANUAL');
    ASSERT (SELECT sum(quantity)=1.6 FROM portfolio_events('book-one','2025-03-04') WHERE instrument_id='example');
END $$;

-- Price alerts use daily peaks in a rolling 364-day window.
DO $$
DECLARE
    feed bigint := ensure_price_feed('example','MANUAL','CHF');
BEGIN
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (feed,'2025-03-05',200),(feed,'2025-03-06',150),(feed,'2026-03-04',110);
    ASSERT (SELECT close_price=110 AND quote_date=DATE '2026-03-04' FROM price_alert_latest('example','CHF'));
    ASSERT (SELECT peak_price=150 FROM price_alert_history('example','CHF','2026-03-04'));
    ASSERT (SELECT count(*)=3 FROM price_alert_history('example','CHF','2025-03-05'));
END $$;
ROLLBACK;
