-- Test upgrades of populated legacy tables in a rolled-back schema.
\set ON_ERROR_STOP on

BEGIN;
-- Flush deferred foreign keys before later migrations alter populated tables.
SET CONSTRAINTS ALL IMMEDIATE;
SET LOCAL plpgsql.check_asserts=on;
CREATE SCHEMA stockify_catalog_migration_test;
SET LOCAL search_path TO stockify_catalog_migration_test;
\ir ../../core/src/main/resources/db/migration/V1__portfolio_and_ledger.sql
\ir ../../core/src/main/resources/db/migration/V2__default_portfolio.sql
\ir ../../core/src/main/resources/db/migration/V3__instrument_fundamentals.sql
\ir ../../core/src/main/resources/db/migration/V4__manual_price_recorded_at.sql
\ir ../../core/src/main/resources/db/migration/V5__accounts_and_sessions.sql
\ir ../../core/src/main/resources/db/migration/V6__remove_empty_legacy_portfolio.sql
INSERT INTO instrument (id,symbol,name,kind,currency) VALUES ('example','EX','Example','STOCK','EUR');
INSERT INTO portfolio (id,name,base_currency) VALUES ('book-one','One','EUR'), ('book-two','Two','EUR');
INSERT INTO stockify_user (id,email,password_hash,role,portfolio_id) VALUES
 ('00000000-0000-0000-0000-000000000001','one@example.test','unused','ADMIN','book-one'),
 ('00000000-0000-0000-0000-000000000002','two@example.test','unused','USER','book-two');
UPDATE portfolio p SET owner_id=u.id FROM stockify_user u WHERE p.id=u.portfolio_id;
INSERT INTO market_price (instrument_id,quote_date,source,currency,close_price,owner_id) VALUES
 ('example','2024-01-02','MANUAL','EUR',8,'00000000-0000-0000-0000-000000000001'),
 ('example','2024-01-02','MANUAL','EUR',9,'00000000-0000-0000-0000-000000000002'),
 ('example','2024-01-02','EODHD.EX.XETRA','EUR',10,NULL),
 ('example','2024-01-03','EODHD.EX.XETRA','EUR',12,NULL);
INSERT INTO instrument_fundamentals(instrument_id,fiscal_year,fiscal_period,period_end,source,currency,pe)
VALUES ('example',2023,'FY','2023-12-31','MANUAL','EUR',30);
INSERT INTO ledger_entry (id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,unit_price,currency,source)
VALUES ('00000000-0000-0000-0000-000000000003','book-one','example','2024-01-02','BUY',10,0,1,10,'EUR','MANUAL');
\ir ../../core/src/main/resources/db/migration/V7__shared_catalog.sql
\ir ../../core/src/main/resources/db/migration/V8__per_share_report_metrics.sql
\ir ../../core/src/main/resources/db/migration/V9__reported_ratios.sql
\ir ../../core/src/main/resources/db/migration/V10__eodhd_quota.sql
INSERT INTO organization(name) VALUES ('Example AG');
INSERT INTO instrument(id,symbol,name,kind,currency,issuer_id)
SELECT 'second-class','EX2','Example B','STOCK','EUR',id FROM organization WHERE name='Example AG';
UPDATE instrument SET issuer_id=(SELECT id FROM organization WHERE name='Example AG') WHERE id='example';
INSERT INTO company_financials(organization_id,fiscal_year,fiscal_period,period_end,source,currency,revenue)
SELECT id,2024,'FY','2024-12-31','SEC.0000000123','EUR',100 FROM organization WHERE name='Example AG';
INSERT INTO instrument_fundamentals(instrument_id,fiscal_year,fiscal_period,period_end,source,currency,eps)
VALUES ('example',2024,'FY','2024-12-31','SEC.0000000123','EUR',2),
       ('second-class',2024,'FY','2024-12-31','SEC.0000000123','EUR',4);
CREATE TEMP TABLE expected_reports AS SELECT * FROM reported_fundamentals;
\ir ../../core/src/main/resources/db/migration/V11__financial_reports_and_market_catalog.sql
INSERT INTO instrument_valuation VALUES ('example','2024-01-02','MANUAL',20),('example','2024-01-03','MANUAL',18);
DO $$
BEGIN
    ASSERT NOT EXISTS ((SELECT * FROM expected_reports EXCEPT ALL SELECT * FROM reported_fundamentals)
                  UNION ALL (SELECT * FROM reported_fundamentals EXCEPT ALL SELECT * FROM expected_reports));
    ASSERT (SELECT sec_cik='0000000123' FROM organization WHERE name='Example AG');
    ASSERT (SELECT count(*)=1 FROM financial_report WHERE organization_id IS NOT NULL AND revenue=100);
    ASSERT ensure_price_feed('example','EODHD.EX.XETRA','EUR')=(SELECT feed_id FROM instrument_price LIMIT 1);
    ASSERT (SELECT count(*)=2 AND count(DISTINCT close_price)=2 FROM legacy_manual_price);
    ASSERT (SELECT count(*)=2 AND count(DISTINCT feed_id)=1 FROM instrument_price);
    ASSERT (SELECT count(*)=1 FROM market_listing WHERE symbol='EX' AND venue='XETRA');
    ASSERT (SELECT pe=30 FROM reported_fundamentals WHERE instrument_id='example' AND fiscal_year=2023);
    ASSERT (SELECT count(*)=1 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT count(*)=0 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000002','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT count(*)=0 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL',true));
END $$;
UPDATE legacy_manual_price SET reviewed_at=now();
UPDATE instrument SET sector='Kommunikation' WHERE id IN ('example','second-class');
INSERT INTO pending_import(id,portfolio_id,filename,payload)
VALUES ('10000000-0000-0000-0000-000000000001','book-one','sample.csv','{"source":"CSV"}');
INSERT INTO pending_identifier(import_id,broker_id,name)
VALUES ('10000000-0000-0000-0000-000000000001','external','Example');
\ir ../../core/src/main/resources/db/migration/V12__catalog_and_import_history.sql
DO $$
BEGIN
    ASSERT (SELECT count(*)=2 FROM "user");
    ASSERT (SELECT count(*)=1 FROM import_batch b JOIN import_instrument_match m ON m.import_id=b.id
            WHERE status='PENDING' AND filename='sample.csv' AND original_csv IS NULL);
    ASSERT to_regclass('stockify_catalog_migration_test.pending_import') IS NULL;
    ASSERT to_regclass('stockify_catalog_migration_test.legacy_manual_price') IS NULL;
    ASSERT EXISTS (SELECT FROM currency WHERE code='EUR');
    ASSERT (SELECT count(*)=1 FROM sector WHERE name='Kommunikation');
    ASSERT (SELECT count(*)=2 FROM instrument WHERE sector='Kommunikation' AND id IN ('example','second-class'));
    UPDATE instrument SET sector='Technology',country='US',currency='USD' WHERE id='example';
    ASSERT EXISTS (SELECT FROM sector WHERE name='Technology');
    ASSERT EXISTS (SELECT FROM country WHERE name='US');
    ASSERT EXISTS (SELECT FROM currency WHERE code='USD');
    ASSERT (SELECT count(*)=1 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL'));
END $$;
UPDATE organization SET country='Deutschland',industry_name=NULL WHERE name='Example AG';
INSERT INTO industry(name) VALUES ('Halbleiter');
UPDATE organization SET industry_name='Halbleiter' WHERE name='Example AG';
UPDATE instrument SET country='DE' WHERE id='example';
SET CONSTRAINTS ALL IMMEDIATE;
INSERT INTO country(name) VALUES ('Frankreich'),('Irland'),('Schweiz'),('Luxemburg'),('Dänemark'),('Taiwan'),('USA'),('Eigenes Land');
\ir ../../core/src/main/resources/db/migration/V13__reference_ids_and_codes.sql
DO $$
BEGIN
    ASSERT (SELECT name='Euro' AND symbol='€' FROM currency WHERE code='EUR');
    ASSERT (SELECT count(*)=8 FROM country WHERE code IN ('DE','US','FR','IE','CH','LU','DK','TW'));
    ASSERT (SELECT country_id=resolve_country('Deutschland') FROM instrument WHERE id='example');
    ASSERT (SELECT country_id=resolve_country('DE') FROM organization WHERE name='Example AG');
    ASSERT resolve_country('USA')=resolve_country('US');
    ASSERT EXISTS (SELECT FROM country WHERE name='Eigenes Land' AND code IS NULL);
    ASSERT (SELECT s.code='TECHNOLOGY' FROM industry b JOIN sector s ON s.id=b.sector_id WHERE b.code='SEMICONDUCTORS');
    ASSERT (SELECT sector='Technologie' AND country='Deutschland' FROM instrument_catalog WHERE id='example');
    UPDATE instrument SET currency='USD' WHERE id='example';
    ASSERT (SELECT currency_id=resolve_currency('USD') FROM instrument WHERE id='example');
END $$;
-- Two different issuers shared a CIK in V14. Their distinct reports are not interchangeable.
INSERT INTO organization(name,sec_cik) VALUES
    ('Legacy A','0000000456'),('Legacy B','0000000456'),('No CIK',NULL);
INSERT INTO instrument(id,symbol,name,kind,currency,issuer_id)
SELECT 'legacy-'||lower(right(name,1)),right(name,1),name,'STOCK','EUR',id
FROM organization WHERE sec_cik='0000000456';
INSERT INTO financial_report(organization_id,fiscal_year,fiscal_period,period_end,source,currency,revenue)
SELECT id,2021,'FY','2021-12-31','SEC.0000000456','EUR',CASE WHEN name='Legacy A' THEN 31 ELSE 72 END
FROM organization WHERE sec_cik='0000000456';
CREATE TEMP TABLE pre_v14_prices AS TABLE instrument_price;
CREATE TEMP TABLE pre_v14_reports AS TABLE reported_fundamentals;
CREATE TEMP TABLE pre_v14_catalog AS TABLE instrument_catalog;
\ir ../../core/src/main/resources/db/migration/V14__normalize_currency_references.sql
DO $$
BEGIN
    ASSERT NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema=current_schema()
        AND table_name IN ('instrument','portfolio','ledger_entry','financial_report','market_listing')
        AND column_name IN ('currency','base_currency'));
    ASSERT NOT EXISTS ((TABLE pre_v14_prices EXCEPT ALL TABLE instrument_price)
        UNION ALL (TABLE instrument_price EXCEPT ALL TABLE pre_v14_prices));
    ASSERT NOT EXISTS ((TABLE pre_v14_reports EXCEPT ALL TABLE reported_fundamentals)
        UNION ALL (TABLE reported_fundamentals EXCEPT ALL TABLE pre_v14_reports));
    ASSERT NOT EXISTS ((TABLE pre_v14_catalog EXCEPT ALL TABLE instrument_catalog)
        UNION ALL (TABLE instrument_catalog EXCEPT ALL TABLE pre_v14_catalog));
    ASSERT ensure_price_feed('example','EODHD.EX.XETRA','EUR')=(SELECT feed_id FROM instrument_price LIMIT 1);
    BEGIN
        UPDATE portfolio SET base_currency_id=resolve_currency('USD') WHERE id='book-one';
        RAISE EXCEPTION 'Non-EUR portfolio accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE "user" SET portfolio_id='book-two' WHERE portfolio_id='book-one';
        SET CONSTRAINTS ALL IMMEDIATE;
        RAISE EXCEPTION 'Another account owns the default portfolio';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
END $$;
\ir ../../core/src/main/resources/db/migration/V15__ledger_and_catalog_invariants.sql
\ir ../../core/src/main/resources/db/migration/V16__organization_identity.sql
\ir ../../core/src/main/resources/db/migration/V17__providers_and_exchanges.sql
\ir ../../core/src/main/resources/db/migration/V18__versioned_reports.sql
DO $$
DECLARE
    org bigint;
    standard bigint;
    changes bigint;
    uploaded uuid := '30000000-0000-0000-0000-000000000001';
BEGIN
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
    ASSERT EXISTS (SELECT FROM catalog_review WHERE category='country' AND name='Eigenes Land');
    ASSERT resolve_currency('GBX') IS NOT NULL;
    ASSERT (SELECT count(*)=1 FROM ledger_entry WHERE voided_at IS NULL AND quantity=1 AND amount=10);
    SELECT id INTO STRICT org FROM organization_profile WHERE sec_cik='0000000123';
    ASSERT find_organization(NULL,'Alternative issuer name','0000000123')=org;
    ASSERT (SELECT count(*)=2 AND count(DISTINCT public_id)=2 FROM organization_profile
            WHERE pending_sec_cik='0000000456' AND sec_cik IS NULL);
    ASSERT (SELECT sec_cik IS NULL AND pending_sec_cik IS NULL FROM organization_profile WHERE name='No CIK');
    ASSERT (SELECT revenue=31 FROM reported_fundamentals WHERE instrument_id='legacy-a');
    ASSERT (SELECT revenue=72 FROM reported_fundamentals WHERE instrument_id='legacy-b');
    BEGIN
        PERFORM record_report('legacy-a',NULL,2021,'FY','2021-12-31',NULL,'SEC.0000000456','EUR',
            '{"revenue":999}','PROVIDER');
        RAISE EXCEPTION 'Unverified SEC update accepted' USING ERRCODE='23514';
    EXCEPTION WHEN SQLSTATE 'P0001' THEN NULL;
    END;
    BEGIN
        PERFORM find_organization(NULL,'New label','0000000456');
        RAISE EXCEPTION 'Ambiguous CIK matched an issuer without confirmation';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    ASSERT (SELECT find_organization(public_id,name,'0000000456')=id FROM organization WHERE name='Legacy B');
    INSERT INTO organization_identifier(organization_id,scheme,identifier)
        SELECT id,'SEC_CIK','0000000456' FROM organization WHERE name='Legacy B';
    ASSERT (SELECT pending_sec_cik IS NULL AND sec_cik='0000000456' FROM organization_profile WHERE name='Legacy B');
    ASSERT (SELECT pending_sec_cik='0000000456' AND sec_cik IS NULL FROM organization_profile WHERE name='Legacy A');
    BEGIN
        INSERT INTO organization_identifier(organization_id,scheme,identifier)
            SELECT id,'SEC_CIK','0000000456' FROM organization WHERE name='Legacy A';
        RAISE EXCEPTION 'Confirmed CIK was assigned twice';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO organization_identifier(organization_id,scheme,identifier)
        SELECT id,'SEC_CIK','0000000789' FROM organization WHERE name='Legacy A';
    ASSERT NOT EXISTS (SELECT FROM organization_profile WHERE pending_sec_cik IS NOT NULL);
    ASSERT (SELECT count(*)=2 FROM organization_cik_review WHERE legacy_cik='0000000456');
    ASSERT NOT EXISTS ((TABLE pre_v14_reports EXCEPT ALL
        SELECT instrument_id,fiscal_year,fiscal_period,source,currency,period_end,revenue,operating_income,
        net_income,total_assets,free_cash_flow,eps,pe,published_on,book_value_per_share,dividend_per_share,
        revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield FROM reported_fundamentals)
        UNION ALL (SELECT instrument_id,fiscal_year,fiscal_period,source,currency,period_end,revenue,operating_income,
        net_income,total_assets,free_cash_flow,eps,pe,published_on,book_value_per_share,dividend_per_share,
        revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield FROM reported_fundamentals
        EXCEPT ALL TABLE pre_v14_reports));
    ASSERT (SELECT count(*)=1 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT count(*)=2 FROM instrument_price WHERE source='EODHD.EX.XETRA');
    ASSERT (SELECT count(*)=1 FROM exchange WHERE code='XETRA');
    standard:=ensure_price_feed('example','EODHD.EX.XETRA','EUR');
    INSERT INTO api_eodhd_feed VALUES ('example',standard,false,false);
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (standard,'2024-01-04',100),(ensure_price_feed('example','EODHD.EX.F','EUR'),'2024-01-04',102);
    ASSERT (SELECT close_price=100 FROM preferred_instrument_price WHERE quote_date='2024-01-04');
    ASSERT (SELECT close_price=100 AND quote_source='EODHD.EX.XETRA' FROM instrument_catalog WHERE id='example');
    -- Prefer a later-created configured feed even when its ID is larger.
    UPDATE api_eodhd_feed SET feed_id=ensure_price_feed('example','EODHD.EX.F','EUR') WHERE instrument_id='example';
    ASSERT (SELECT close_price=102 FROM preferred_instrument_price WHERE quote_date='2024-01-04');
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (ensure_price_feed('example','MANUAL','EUR'),'2024-01-04',101),
        (ensure_price_feed('example','MANUAL','EUR'),'2024-01-02',99);
    -- A manual quote on only one of the comparison dates cannot replace half a pair.
    ASSERT (SELECT close_before=10 AND close_after=12 FROM stocks_with_falling_pe(
        '00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT close_price=101 FROM preferred_instrument_price WHERE quote_date='2024-01-04');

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
\ir ../../core/src/main/resources/db/migration/V19__corporate_actions_and_fx.sql
DO $$
DECLARE
    owner_uuid uuid := '00000000-0000-0000-0000-000000000001';
    action_uuid uuid;
    manual bigint := resolve_source('MANUAL');
    eur bigint := resolve_currency('EUR');
    usd bigint := resolve_currency('USD');
BEGIN
    ASSERT (SELECT count(*)=1 FROM ledger_entry WHERE instrument_id='example' AND quantity=1
        AND amount=10 AND original_currency_id IS NULL AND corporate_action_id IS NULL);
    ASSERT (SELECT count(*) FROM eur_instrument_price)=(SELECT count(*) FROM instrument_price WHERE currency='EUR');
    INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id,recorded_by)
    VALUES ('example','2024-01-04',2,1,manual,owner_uuid) RETURNING id INTO action_uuid;
    ASSERT (SELECT state='AVAILABLE' AND before_units=1 AND after_units=2 FROM portfolio_splits('book-one'));
    ASSERT NOT EXISTS (SELECT FROM portfolio_splits('book-two'));
    BEGIN
        INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,currency_id,source,corporate_action_id)
        VALUES (gen_random_uuid(),'book-one','example','2024-01-04','SPLIT',0,0,2,eur,'MANUAL',action_uuid);
        RAISE EXCEPTION 'Invalid split accepted';
    EXCEPTION WHEN SQLSTATE 'P6001' THEN NULL;
    END;
    INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,currency_id,source,corporate_action_id)
    VALUES (gen_random_uuid(),'book-one','example','2024-01-04','SPLIT',0,0,1,eur,'MANUAL',action_uuid);
    ASSERT (SELECT state='APPLIED' FROM portfolio_splits('book-one'));
    BEGIN
        UPDATE ledger_entry SET quantity=2 WHERE portfolio_id='book-one' AND type='BUY';
        RAISE EXCEPTION 'Split basis overwritten';
    EXCEPTION WHEN SQLSTATE 'P6001' THEN NULL;
    END;
    BEGIN
        UPDATE corporate_action SET new_units=3 WHERE id=action_uuid;
        RAISE EXCEPTION 'Referenced split overwritten';
    EXCEPTION WHEN SQLSTATE 'P6001' THEN NULL;
    END;
    BEGIN
        INSERT INTO fx_rate VALUES(eur,'2024-01-01',manual,1,owner_uuid);
        RAISE EXCEPTION 'EUR as foreign currency accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ledger_entry(id,portfolio_id,booking_date,type,amount,fee,currency_id,source,
            original_currency_id,original_amount,original_fee,eur_per_unit)
        VALUES(gen_random_uuid(),'book-one','2024-01-02','DEPOSIT',10,0,eur,'MANUAL',usd,10,0,0.9);
        RAISE EXCEPTION 'Inconsistent settlement accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
-- Simulate one confirmed and one still unresolved legacy claim at upgrade.
DELETE FROM organization_identifier WHERE scheme='SEC_CIK' AND identifier='0000000789';
CREATE TEMP TABLE pre_v20_identifiers AS TABLE organization_identifier;
CREATE TEMP TABLE pre_v20_revisions AS TABLE report_revision;
\ir ../../core/src/main/resources/db/migration/V20__retire_cik_review.sql
DO $$
DECLARE
    a bigint := (SELECT id FROM organization WHERE name='Legacy A');
    b bigint := (SELECT id FROM organization WHERE name='Legacy B');
    shared_source bigint := resolve_source('SEC.0000000456');
BEGIN
    ASSERT to_regclass('stockify_catalog_migration_test.organization_cik_review') IS NULL;
    ASSERT NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema=current_schema()
        AND table_name='organization_profile' AND column_name='pending_sec_cik');
    ASSERT NOT EXISTS ((TABLE pre_v20_identifiers EXCEPT ALL TABLE organization_identifier)
        UNION ALL (TABLE organization_identifier EXCEPT ALL TABLE pre_v20_identifiers));
    ASSERT NOT EXISTS ((TABLE pre_v20_revisions EXCEPT ALL TABLE report_revision)
        UNION ALL (TABLE report_revision EXCEPT ALL TABLE pre_v20_revisions));
    ASSERT (SELECT sec_cik IS NULL FROM organization_profile WHERE id=a);
    ASSERT (SELECT sec_cik='0000000456' FROM organization_profile WHERE id=b);
    ASSERT (SELECT revenue=31 FROM reported_fundamentals WHERE instrument_id='legacy-a');
    ASSERT (SELECT revenue=72 FROM reported_fundamentals WHERE instrument_id='legacy-b');
    ASSERT find_organization(NULL,'Alternative label','0000000456')=b;
    ASSERT find_organization(NULL,'Legacy A','0000000789')=a;
    BEGIN
        PERFORM find_organization(NULL,'Legacy A','0000000456');
        RAISE EXCEPTION 'Conflicting issuer and CIK accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO organization_identifier VALUES (a,'SEC_CIK','0000000456');
        RAISE EXCEPTION 'CIK assigned to two issuers';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    ASSERT sec_source_cik(b,shared_source)='0000000456';
    ASSERT sec_source_cik(a,shared_source) IS NULL;
    BEGIN
        PERFORM record_report('legacy-a',NULL,2021,'FY','2021-12-31',NULL,'SEC.0000000456','EUR',
            '{"revenue":999}','PROVIDER');
        RAISE EXCEPTION 'SEC update for a different issuer accepted' USING ERRCODE='23514';
    EXCEPTION WHEN SQLSTATE 'P0001' THEN NULL;
    END;
    ASSERT record_report('legacy-b',NULL,2021,'FY','2021-12-31',NULL,'SEC.0000000456','EUR',
        '{"revenue":73}','PROVIDER');
    DELETE FROM organization_identifier WHERE organization_id=b AND scheme='SEC_CIK';
    ASSERT sec_source_cik(a,shared_source) IS NULL AND sec_source_cik(b,shared_source) IS NULL;
    ASSERT record_report('legacy-a',NULL,2022,'FY','2022-12-31',NULL,'SEC.0000000789','EUR',
        '{"revenue":40}','PROVIDER');
    ASSERT sec_source_cik(a,resolve_source('SEC.0000000789'))='0000000789';
END $$;
\ir ../../core/src/main/resources/db/migration/V21__financial_report_names.sql
DO $$
DECLARE
    issuer bigint := (SELECT id FROM organization WHERE name='Legacy B');
BEGIN
    ASSERT to_regclass('financial_report_v14') IS NULL;
    ASSERT to_regclass('reported_fundamentals_v14') IS NULL;
    ASSERT (SELECT revenue=72 FROM financial_report WHERE organization_id=issuer AND fiscal_year=2021);
    ASSERT (SELECT revenue=72 FROM reported_fundamentals_archive WHERE instrument_id='legacy-b' AND fiscal_year=2021);
    ASSERT (SELECT revenue=73 FROM financial_report_export WHERE organization_id=issuer AND fiscal_year=2021);
    ASSERT (SELECT revenue=73 FROM reported_fundamentals WHERE instrument_id='legacy-b' AND fiscal_year=2021);
    BEGIN
        DELETE FROM financial_report WHERE organization_id=issuer;
        RAISE EXCEPTION 'Archived reports lost their write protection';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
UPDATE instrument SET sector_id=resolve_sector('Zyklischer Konsum') WHERE id='example';
SELECT resolve_sector('CONSUMER_STAPLES');
\ir ../../core/src/main/resources/db/migration/V22__consumer_sectors.sql
DO $$
BEGIN
    ASSERT (SELECT s.code='CONSUMER_DISCRETIONARY' AND s.name='Zyklischer Konsum'
            FROM instrument i JOIN sector s ON s.id=i.sector_id WHERE i.id='example');
    ASSERT (SELECT name='Nichtzyklischer Konsum' FROM sector WHERE code='CONSUMER_STAPLES');
    ASSERT (SELECT name='Konsum' FROM sector WHERE code='CONSUMER');
END $$;
\ir ../../core/src/main/resources/db/migration/V23__portable_instrument_identity.sql
DO $$
BEGIN
    ASSERT (SELECT count(DISTINCT public_id)=count(*) FROM instrument);
    INSERT INTO instrument_alias(public_id,instrument_id) VALUES(gen_random_uuid(),'example');
    ASSERT (SELECT count(*)=1 FROM instrument_alias WHERE instrument_id='example');
END $$;
\ir ../../core/src/main/resources/db/migration/V24__personal_access_tokens.sql
DO $$
BEGIN
    INSERT INTO access_token(id, user_id, name, scope, token_hash, expires_at)
    VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Reporting', 'READ_ONLY',
            decode(repeat('00', 32), 'hex'), now() + interval '30 days');
    ASSERT (SELECT count(*)=1 FROM access_token WHERE expires_at > now());
    BEGIN
        UPDATE access_token SET scope='ADMIN';
        RAISE EXCEPTION 'Invalid token scope accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
\ir ../../core/src/main/resources/db/migration/V25__user_administration_scope.sql
DO $$
BEGIN
    ASSERT (SELECT scope='READ_ONLY' FROM access_token);
    UPDATE access_token SET scope='USER_ADMIN';
    ASSERT (SELECT scope='USER_ADMIN' FROM access_token);
    BEGIN
        UPDATE access_token SET scope='ADMIN';
        RAISE EXCEPTION 'Invalid token scope accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
INSERT INTO access_token(id, user_id, name, scope, token_hash, created_at, expires_at)
VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Expired', 'READ_ONLY',
        decode(repeat('11', 32), 'hex'), now() - interval '2 days', now() - interval '1 day');
\ir ../../core/src/main/resources/db/migration/V26__account_keys.sql
DO $$
BEGIN
    ASSERT (SELECT role='ADMIN' AND scope='USER_ADMIN' FROM access_token WHERE name='Reporting');
    ASSERT (SELECT role='USER' AND scope='READ_ONLY' AND expires_at <= now() FROM access_token WHERE name='Expired');
    INSERT INTO access_token(id, user_id, name, token_hash, expires_at)
    VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Default',
            decode(repeat('22', 32), 'hex'), now() + interval '30 days');
    ASSERT (SELECT role='USER' AND scope IS NULL FROM access_token WHERE name='Default');
    BEGIN
        UPDATE access_token SET role='OTHER' WHERE name='Default';
        RAISE EXCEPTION 'Invalid token role accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
\ir ../../core/src/main/resources/db/migration/V27__remove_access_token_scope.sql
DO $$
BEGIN
    ASSERT NOT EXISTS (SELECT 1 FROM information_schema.columns
                       WHERE table_schema=current_schema() AND table_name='access_token' AND column_name='scope');
    ASSERT (SELECT expires_at <= statement_timestamp() FROM access_token WHERE name='Reporting');
    ASSERT (SELECT expires_at = now() - interval '1 day' FROM access_token WHERE name='Expired');
    ASSERT (SELECT role='USER' AND expires_at = now() + interval '30 days' FROM access_token WHERE name='Default');
    INSERT INTO access_token(id, user_id, name, role, token_hash, expires_at)
    VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Admin', 'ADMIN',
            decode(repeat('33', 32), 'hex'), now() + interval '30 days');
    ASSERT (SELECT role='ADMIN' FROM access_token WHERE name='Admin');
END $$;
\ir ../../core/src/main/resources/db/migration/V28__optional_access_token_expiry.sql
DO $$
BEGIN
    ASSERT (SELECT expires_at = now() - interval '1 day' FROM access_token WHERE name='Expired');
    ASSERT (SELECT expires_at = now() + interval '30 days' FROM access_token WHERE name='Default');
    INSERT INTO access_token(id, user_id, name, token_hash, expires_at) VALUES
        (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Unlimited',
         decode(repeat('44', 32), 'hex'), now() + CAST(NULL AS interval)),
        (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', 'Omitted',
         decode(repeat('55', 32), 'hex'), DEFAULT);
    ASSERT (SELECT expires_at IS NULL FROM access_token WHERE name='Unlimited');
    ASSERT (SELECT expires_at = now() + interval '30 days' FROM access_token WHERE name='Omitted');
    ASSERT timestamp '2024-02-29 12:00' + CAST('P1Y' AS interval) = timestamp '2025-02-28 12:00';
    ASSERT timestamp '2023-03-01 12:00' + CAST('P5Y' AS interval) = timestamp '2028-03-01 12:00';
END $$;
\ir ../../core/src/main/resources/db/migration/V29__instrument_daily_change.sql
DO $$
BEGIN
    ASSERT (SELECT daily_change_pct IS NULL FROM instrument_catalog WHERE id='example');
    INSERT INTO market_price(feed_id,quote_date,close_price) VALUES
        (ensure_price_feed('example','MANUAL','EUR'),'2024-01-05',100),
        (ensure_price_feed('example','EODHD.EX.F','EUR'),'2024-01-05',110),
        (ensure_price_feed('example','MANUAL','USD'),'2024-01-06',150),
        (ensure_price_feed('example','MANUAL','EUR'),'2024-01-08',105);
    ASSERT (SELECT daily_change_pct=5 FROM instrument_catalog WHERE id='example');
END $$;
\ir ../../core/src/main/resources/db/migration/V30__retire_portable_instrument_ids.sql
DO $$
BEGIN
    ASSERT (SELECT count(*)=1 FROM instrument_alias WHERE instrument_id='example');
    ASSERT (SELECT public_id IS NOT NULL FROM instrument WHERE id='example');
END $$;
DELETE FROM instrument_alias WHERE instrument_id='example';
-- Repeat V30 after removing the alias that prevented retirement.
\ir ../../core/src/main/resources/db/migration/V30__retire_portable_instrument_ids.sql
DO $$
DECLARE
    batch uuid := gen_random_uuid();
    first_ref text := 'csv:'||repeat('a',64)||':';
    second_ref text := 'csv:v2:'||repeat('a',64)||':'||repeat('b',64)||':3';
BEGIN
    ASSERT to_regclass('stockify_catalog_migration_test.instrument_alias') IS NULL;
    ASSERT NOT EXISTS (SELECT FROM information_schema.columns WHERE table_schema=current_schema()
                       AND table_name='instrument' AND column_name='public_id');
    ASSERT (SELECT count(*)=count(public_id) FROM organization);
    ASSERT to_regclass('stockify_catalog_migration_test.instrument_broker_alias') IS NOT NULL;
    INSERT INTO import_batch(id,portfolio_id,source,filename,inserted_count,duplicate_count,conflict_count,status,pending_payload)
    VALUES(batch,'book-one','CSV','exact.csv',5,0,0,'PENDING',
        jsonb_build_object('transactions',jsonb_build_array(
            jsonb_build_object('externalReference',second_ref,'amount','42'),
            jsonb_build_object('externalReference','tr:pending'))));
    INSERT INTO ledger_entry(id,portfolio_id,booking_date,booked_at,type,amount,fee,currency_id,source,import_batch_id,external_reference)
    SELECT gen_random_uuid(),'book-one',DATE '2026-03-01',ts,kind,gross,0,resolve_currency('EUR'),'CSV',batch,ref
    FROM (VALUES
        (NULL::timestamptz,'DEPOSIT',1.000000000000000001,first_ref||'1'),
        (NULL,'DEPOSIT',1.000000000000000002,first_ref||'2'),
        ('2026-03-01T10:00:00.123456+01:00','TAX_REFUND',12.340,'csv:v2:'||repeat('c',64)||':'||repeat('d',64)||':1'),
        ('2026-03-01T09:00:00.123456Z','TAX_REFUND',12.34,'csv:v2:'||repeat('e',64)||':'||repeat('f',64)||':1'),
        (NULL,'DEPOSIT',42,second_ref)
    ) AS incoming(ts,kind,gross,ref);
END $$;
\ir ../../core/src/main/resources/db/migration/V31__exact_csv_references.sql
DO $$
DECLARE
    expected text := 'csv:sha256:'||repeat('b',64)||':3';
BEGIN
    -- Same fixtures as web/tests/booking-identity.test.ts
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference='csv:sha256:801922d04ad04153ffb636d4bd4112fbe12f0d8a3cc61e7b9bc00a2fd8ff6dc9:1');
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference='csv:sha256:004dbd20061adcf0cd32af89b4d2afd3f2df735ff7789c2ede1286b479c9ac70:1');
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference='csv:sha256:e5ddf3fe125ab80a57b56fd6ceff7d72161bcfbdd9dff9e6545fd50d296d1904:1');
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference='csv:sha256:e5ddf3fe125ab80a57b56fd6ceff7d72161bcfbdd9dff9e6545fd50d296d1904:2');
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference=expected);
    ASSERT EXISTS (SELECT FROM ledger_entry WHERE external_reference='tr:roundtrip');
    ASSERT (SELECT pending_payload#>>'{transactions,0,externalReference}'=expected AND
                   pending_payload#>>'{transactions,1,externalReference}'='tr:pending'
            FROM import_batch WHERE filename='exact.csv');
END $$;
\ir ../../core/src/main/resources/db/migration/V32__carry_forward_fx_rates.sql
DO $$
DECLARE
    owner_uuid uuid := '00000000-0000-0000-0000-000000000001';
    usd bigint := resolve_currency('USD');
    manual bigint := resolve_source('MANUAL');
BEGIN
    -- The V29 fixture contains a USD quote of 150 on January 6.
    INSERT INTO fx_rate(currency_id,rate_date,source_id,eur_per_unit,recorded_by)
    VALUES (usd,'2024-01-07',manual,0.5,owner_uuid);
    ASSERT NOT EXISTS (SELECT FROM eur_instrument_price
        WHERE instrument_id='example' AND quote_date='2024-01-06' AND original_currency='USD');
    INSERT INTO fx_rate(currency_id,rate_date,source_id,eur_per_unit,recorded_by) VALUES
        (usd,'2022-01-01',manual,0.6,owner_uuid),
        (usd,'2023-01-01',manual,0.8,owner_uuid),
        (usd,'2023-01-01',resolve_source('EODHD.FX'),0.9,owner_uuid);
    ASSERT (SELECT rate_date=DATE '2023-01-01' AND close_price=120 AND fx_source='MANUAL'
        FROM eur_instrument_price
        WHERE instrument_id='example' AND quote_date='2024-01-06' AND original_currency='USD');
    INSERT INTO fx_rate(currency_id,rate_date,source_id,eur_per_unit,recorded_by)
    VALUES (usd,'2024-01-06',resolve_source('EODHD.FX'),0.9,owner_uuid);
    ASSERT (SELECT rate_date=DATE '2024-01-06' AND close_price=135
        FROM eur_instrument_price
        WHERE instrument_id='example' AND quote_date='2024-01-06' AND original_currency='USD');
END $$;
UPDATE api_eodhd_quota SET utc_day = DATE '2026-03-01', calls_used = 11,
    request_times = ARRAY[1704067200000]::bigint[], blocked_until = 1704067200123;
\ir ../../core/src/main/resources/db/migration/V33__provider_usage.sql
\ir ../../core/src/main/resources/db/migration/V34__persistent_market_sync.sql
DO $$
DECLARE
    first_run uuid := gen_random_uuid();
    second_run uuid := gen_random_uuid();
BEGIN
    ASSERT to_regclass('api_eodhd_quota') IS NULL;
    ASSERT (SELECT utc_day = DATE '2026-03-01' AND credits_used = 11
               AND blocked_until = timestamptz '2024-01-01 00:00:00.123+00'
            FROM api_provider_usage WHERE provider = 'EODHD');
    INSERT INTO market_sync_run(id, mode, scheduled) VALUES (first_run, 'PRICES', true);
    INSERT INTO market_sync_item(run_id, position, instrument_id, mapping_hash)
    VALUES (first_run, 0, 'example', repeat('a',64)), (first_run, 1, 'second-class', repeat('b',64));
    INSERT INTO market_sync_run(id, mode, scheduled) VALUES (second_run, 'SEC_REPORTS', false)
        ON CONFLICT (state) WHERE state = 'RUNNING' DO NOTHING;
    ASSERT NOT FOUND;
    UPDATE market_sync_item SET state = 'SAVED', saved = 1 WHERE run_id = first_run AND position = 0;
    UPDATE market_sync_run SET state = 'STOPPED', finished_at = now(), stop_reason = 'Test' WHERE id = first_run;
    INSERT INTO market_sync_run(id, mode, scheduled) VALUES (second_run, 'SEC_REPORTS', false);
    ASSERT (SELECT count(*) = 1 FROM market_sync_item WHERE run_id = first_run AND state IS NULL);
    ASSERT (SELECT count(*) = 2 FROM market_sync_run);
END $$;
\ir ../../core/src/main/resources/db/migration/V35__preferred_price_feed.sql
\ir ../../core/src/main/resources/db/migration/V36__market_data_revisions.sql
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
\ir ../../core/src/main/resources/db/migration/V37__market_data_pull.sql
DO $$
BEGIN
    ASSERT NOT EXISTS (SELECT FROM market_data_pull);
    INSERT INTO fx_rate(currency_id, rate_date, source_id, eur_per_unit, source_updated_at)
        VALUES (resolve_currency('USD'), '2026-02-02', resolve_source('ECB'), 0.83, now());
    BEGIN
        INSERT INTO fx_rate(currency_id, rate_date, source_id, eur_per_unit)
            VALUES (resolve_currency('USD'), '2026-02-03', resolve_source('MANUAL'), 0.84);
        RAISE EXCEPTION 'Missing both user and provider revision';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
\ir ../../core/src/main/resources/db/migration/V38__market_data_pull_progress.sql
\ir ../../core/src/main/resources/db/migration/V39__portfolio_currencies.sql
DO $$
DECLARE
    owner_uuid uuid := '00000000-0000-0000-0000-000000000001';
    usd bigint := resolve_currency('USD');
    eur bigint := resolve_currency('EUR');
    chf bigint := resolve_currency('CHF');
    manual bigint := resolve_source('MANUAL');
BEGIN
    ASSERT (SELECT rate=0.83 AND rate_date=DATE '2026-02-02' FROM fx_conversion('USD','EUR','2026-02-03'));
    ASSERT (SELECT rate=0.8 AND source='MANUAL' FROM fx_conversion('USD','EUR','2023-01-01'));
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
END $$;
\ir ../../core/src/main/resources/db/migration/V40__currency_pairs_and_settlements.sql
\ir ../../core/src/main/resources/db/migration/V41__retire_verified_report_archive.sql
DO $$
DECLARE
    usd bigint := resolve_currency('USD');
    eur bigint := resolve_currency('EUR');
    owner_uuid uuid := '00000000-0000-0000-0000-000000000001';
BEGIN
    ASSERT to_regclass('financial_report') IS NULL AND to_regclass('reported_fundamentals_archive') IS NULL;
    ASSERT EXISTS (SELECT FROM financial_report_export WHERE fiscal_year=2021 AND revenue=73);
    ASSERT EXISTS (SELECT FROM report_history WHERE origin='LEGACY' AND metrics->>'revenue' IS NOT NULL);
    ASSERT EXISTS (SELECT FROM fx_rate WHERE source_id=resolve_source('ECB') AND rate_date='2026-02-02'
                   AND base_currency_id=eur AND quote_currency_id=usd AND source_updated_at IS NOT NULL);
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
\ir ../../core/src/main/resources/db/migration/V42__portfolio_price_selection.sql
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
\ir ../../core/src/main/resources/db/migration/V43__market_data_splits.sql
\ir ../../core/src/main/resources/db/migration/V44__automatic_splits.sql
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
\ir ../../core/src/main/resources/db/migration/V45__sync_source.sql
DO $$
BEGIN
    ASSERT (SELECT sync_source = 'DIRECT' FROM market_sync_run WHERE scheduled);
    ASSERT (SELECT sync_source IS NULL FROM market_sync_run WHERE NOT scheduled);
    UPDATE market_sync_run SET sync_source='MARKET_DATA' WHERE NOT scheduled;
    UPDATE market_sync_item SET latest_price_date='2026-01-02' WHERE state='SAVED';
    ASSERT (SELECT latest_price_date=DATE '2026-01-02' FROM market_sync_item WHERE state='SAVED');
END $$;
\ir ../../core/src/main/resources/db/migration/V46__notifications.sql
\ir ../../core/src/main/resources/db/migration/V47__price_alerts.sql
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
