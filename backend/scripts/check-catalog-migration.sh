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
  cat <<'SQL'
INSERT INTO instrument_valuation VALUES ('example','2024-01-02','MANUAL',20),('example','2024-01-03','MANUAL',18);
DO $$
BEGIN
    ASSERT (SELECT count(*)=2 AND count(DISTINCT close_price)=2 FROM legacy_manual_price);
    ASSERT (SELECT count(*)=2 AND count(DISTINCT feed_id)=1 FROM instrument_price);
    ASSERT (SELECT count(*)=1 FROM listing WHERE symbol='EX' AND venue='XETRA');
    ASSERT (SELECT pe=30 FROM reported_fundamentals WHERE instrument_id='example');
    ASSERT (SELECT count(*)=1 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT count(*)=0 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000002','book-one','2024-01-02','2024-01-03','MANUAL'));
    ASSERT (SELECT count(*)=0 FROM stocks_with_falling_pe('00000000-0000-0000-0000-000000000001','book-one','2024-01-02','2024-01-03','MANUAL',true));
END $$;
ROLLBACK;
SQL
} | docker compose exec -T db sh -c 'exec psql --no-psqlrc --username="$POSTGRES_USER" --dbname="$POSTGRES_DB" --set=ON_ERROR_STOP=on'
