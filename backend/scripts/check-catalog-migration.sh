#!/bin/sh
# Exercise populated pre-V7 tables in an isolated, rolled-back schema on the CI PostgreSQL instance.
set -eu
migrations=backend/src/main/resources/db/migration
{
  cat <<'SQL'
BEGIN;
CREATE SCHEMA stockify_catalog_migration_test;
SET LOCAL search_path TO stockify_catalog_migration_test;
SQL
  cat "$migrations"/V[1-6]__*.sql
  cat <<'SQL'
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
SQL
  cat "$migrations"/V7__shared_catalog.sql
  cat "$migrations"/V8__per_share_report_metrics.sql
  cat "$migrations"/V9__reported_ratios.sql
  cat "$migrations"/V10__eodhd_quota.sql
  cat <<'SQL'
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
SQL
  cat "$migrations"/V11__financial_reports_and_market_catalog.sql
  cat <<'SQL'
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
ROLLBACK;
SQL
} | docker compose exec -T db sh -c 'exec psql --no-psqlrc --username="$POSTGRES_USER" --dbname="$POSTGRES_DB" --set=ON_ERROR_STOP=on'
