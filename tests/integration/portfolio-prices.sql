-- Run on a disposable migrated Core database with at least one test user.
-- A newly created index can be unavailable within the migration transaction
-- itself (pg_index.indcheckxmin), so measure in a separate transaction.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL plpgsql.check_asserts=on;
\if :{?instruments}
\else
\set instruments 20
\endif
\if :{?days}
\else
\set days 100
\endif
CREATE TEMP TABLE workload AS SELECT :instruments::int AS assets,:days::int AS days;
INSERT INTO portfolio(id,name,base_currency_id,owner_id)
    VALUES ('load-test','Synthetic prices',resolve_currency('EUR'),(SELECT id FROM "user" ORDER BY id LIMIT 1));
INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,rate,source_id,recorded_by)
    SELECT resolve_currency('USD'),resolve_currency('EUR'),'2040-01-01',0.8,resolve_source('MANUAL'),owner_id
    FROM portfolio WHERE id='load-test';
INSERT INTO instrument(id,symbol,name,kind,currency_id)
    SELECT 'load-'||n,'LOAD'||n,'Synthetic '||n,'STOCK',resolve_currency('USD')
    FROM generate_series(1,:instruments) n;
INSERT INTO ledger_entry(id,portfolio_id,instrument_id,booking_date,type,amount,fee,quantity,unit_price,currency_id,source)
    SELECT gen_random_uuid(),'load-test',id,'2040-01-01','BUY',1,0,1,1,resolve_currency('EUR'),'MANUAL'
    FROM instrument WHERE id ~ '^load-[0-9]+$';
INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
    SELECT id,resolve_exchange('XNAS'),symbol,currency_id FROM instrument WHERE id ~ '^load-[0-9]+$';
INSERT INTO market_price_feed(listing_id,source_id)
    SELECT id,resolve_source('MANUAL') FROM market_listing WHERE instrument_id LIKE 'load-%';
INSERT INTO market_price(feed_id,quote_date,close_price)
    SELECT f.id,DATE '2040-01-01'+day,100+day
    FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
    CROSS JOIN generate_series(0,:days-1) day WHERE l.instrument_id ~ '^load-[0-9]+$';
ANALYZE market_price;
ANALYZE market_listing;
ANALYZE market_price_feed;
ANALYZE ledger_entry;
DO $$
DECLARE
    w workload%ROWTYPE;
    last_day date;
    started timestamptz;
BEGIN
    SELECT * INTO STRICT w FROM workload;
    last_day:=DATE '2040-01-01'+w.days-1;
    started:=clock_timestamp();
    ASSERT (SELECT count(*)=w.assets AND bool_and(quote_date=last_day AND exchange_rate=0.8
                AND close_price=(99+w.days)*0.8 AND original_currency='USD')
            FROM portfolio_prices('load-test',last_day,last_day) WHERE instrument_id LIKE 'load-%');
    RAISE NOTICE 'Latest quotes for % instruments across % observations in %',
        w.assets,w.assets*w.days,clock_timestamp()-started;
    ASSERT (SELECT count(*)=w.assets*least(w.days,7) AND bool_and(close_price=original_price*0.8)
            FROM portfolio_prices('load-test',last_day,last_day,last_day-6) WHERE instrument_id LIKE 'load-%');
END $$;
ROLLBACK;
