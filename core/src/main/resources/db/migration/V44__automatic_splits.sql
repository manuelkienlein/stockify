-- A worker may have to resume after either of the two EODHD requests.
ALTER TABLE market_sync_item ADD COLUMN splits_checkpoint integer CHECK (splits_checkpoint >= 0);

-- Replay the journal and the catalog together, once per instrument. AVAILABLE
-- and WAITING still describe the order for explicit bookings. Both are already
-- effective for valuation. A real booking replaces that day's computed delta.
CREATE OR REPLACE FUNCTION portfolio_splits(book_id varchar)
RETURNS TABLE(action_id uuid, instrument_id varchar, ex_date date, new_units integer, old_units integer,
              provider_source varchar, before_units numeric, after_units numeric, state text, entry_id uuid)
LANGUAGE plpgsql STABLE AS $$
DECLARE
    event record;
    current_id varchar;
    units numeric;
    uncertain boolean;
    pending boolean;
BEGIN
    FOR event IN
        WITH journal AS MATERIALIZED (
            SELECT l.instrument_id, l.booking_date, l.type, l.quantity, l.booked_at, l.sequence,
                   l.id, l.corporate_action_id
            FROM ledger_entry l WHERE l.portfolio_id=book_id AND l.voided_at IS NULL
              AND l.type IN ('BUY','SELL','SPLIT')
        ), actions AS (
            SELECT a.*, d.source, booked.id AS booking, booked.corporate_action_id AS linked,
                   h.last_linked
            FROM (SELECT j.instrument_id, max(j.booking_date) FILTER (WHERE j.corporate_action_id IS NOT NULL) last_linked
                  FROM journal j GROUP BY j.instrument_id) h
            JOIN corporate_action a ON a.instrument_id=h.instrument_id
            JOIN source_catalog d ON d.id=a.source_id
            LEFT JOIN (SELECT DISTINCT ON (j.instrument_id,j.booking_date) j.*
                       FROM journal j WHERE j.type='SPLIT' ORDER BY j.instrument_id,j.booking_date,j.sequence) booked
                ON booked.instrument_id=a.instrument_id AND booked.booking_date=a.ex_date
        )
        SELECT coalesce(j.instrument_id,a.instrument_id) AS asset, j.type AS kind, j.quantity AS delta,
               j.booked_at, j.sequence, a.id AS action, a.ex_date, a.new_units, a.old_units, a.source,
               a.booking, a.linked, a.last_linked
        FROM journal j FULL JOIN actions a ON j.id=a.booking
        ORDER BY coalesce(j.instrument_id,a.instrument_id), coalesce(j.booking_date,a.ex_date),
                 a.id IS NULL, j.booked_at NULLS LAST, j.sequence
    LOOP
        IF current_id IS DISTINCT FROM event.asset THEN
            current_id := event.asset;
            units := 0;
            uncertain := false;
            pending := false;
        END IF;
        IF event.action IS NOT NULL AND (units>0 OR uncertain OR event.booking IS NOT NULL) THEN
            action_id := event.action;
            instrument_id := current_id;
            ex_date := event.ex_date;
            new_units := event.new_units;
            old_units := event.old_units;
            provider_source := event.source;
            entry_id := event.booking;
            before_units := units;
            after_units := round(units*new_units/old_units,18);
            IF event.booking IS NOT NULL THEN
                state := CASE WHEN event.linked IS NULL THEN 'BOOKED' ELSE 'APPLIED' END;
                after_units := units+event.delta;
            ELSIF ex_date>current_date THEN
                state := 'UPCOMING';
            ELSIF uncertain OR units<=0 OR after_units>=1e20 OR event.last_linked>ex_date
                  OR mod(units*new_units*1000000000000000000::numeric,old_units)<>0 THEN
                state := 'REVIEW';
                uncertain := true;
            ELSE
                state := CASE WHEN pending THEN 'WAITING' ELSE 'AVAILABLE' END;
                units := after_units;
                pending := true;
            END IF;
            RETURN NEXT;
        END IF;
        IF event.kind IS NOT NULL THEN
            IF event.kind='SPLIT' AND units<=0 THEN uncertain := true; END IF;
            units := units + CASE WHEN event.kind='SELL' THEN -event.delta ELSE event.delta END;
            IF units<0 OR (event.kind='SPLIT' AND units=0) THEN uncertain := true; END IF;
        END IF;
    END LOOP;
END $$;

-- Only real journal rows have an id. A missing delta requests review instead
-- of silently valuing an uncertain quantity at a post-split price.
CREATE FUNCTION portfolio_events(book_id varchar, through_date date)
RETURNS TABLE(id uuid, sequence bigint, booking_date date, booked_at timestamptz, type varchar,
              amount numeric, fee numeric, quantity numeric, unit_price numeric, source varchar,
              instrument_id varchar, opening_split boolean)
LANGUAGE sql STABLE AS $$
    WITH actions AS MATERIALIZED (SELECT * FROM portfolio_splits(book_id))
    SELECT l.id, l.sequence, l.booking_date, l.booked_at, l.type, l.amount, l.fee,
           l.quantity, l.unit_price, l.source, l.instrument_id, a.entry_id IS NOT NULL
    FROM ledger_entry l LEFT JOIN actions a ON a.entry_id=l.id
    WHERE l.portfolio_id=book_id AND l.booking_date<=through_date AND l.voided_at IS NULL
    UNION ALL
    SELECT NULL, 0, a.ex_date, NULL, 'SPLIT', 0, 0,
           CASE WHEN a.state<>'REVIEW' THEN a.after_units-a.before_units END,
           NULL, a.provider_source, a.instrument_id, true
    FROM actions a WHERE a.ex_date<=through_date AND a.state IN ('AVAILABLE','WAITING','REVIEW')
$$;

-- Use the same price basis for chart pages, last prices and comparisons,
-- regardless of which part of the price history was requested.
CREATE FUNCTION split_adjusted_price(asset varchar, quoted date, price numeric)
RETURNS numeric LANGUAGE sql STABLE STRICT AS $$
    SELECT round(price*split_product(a.old_units)/split_product(a.new_units),18)
    FROM corporate_action a
    WHERE a.instrument_id=asset AND a.ex_date>quoted AND a.ex_date<=current_date
$$;

-- Keep the last quoted price and the daily comparison in consistent units,
-- even when no new quote has arrived since the ex-date.
CREATE OR REPLACE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,denomination.code AS currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,
       split_adjusted_price(i.id,q.quote_date,q.close_price)::numeric(38,18) close_price,
       q.quote_date,q.currency quote_currency,q.source quote_source,
       (q.close_price*change.new_units-prev.close_price*change.old_units)*100/
           (prev.close_price*change.old_units) AS daily_change_pct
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
) q ON true
LEFT JOIN LATERAL (
    SELECT p.quote_date,p.close_price FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.currency=q.currency AND p.quote_date<q.quote_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) prev ON true
CROSS JOIN LATERAL (
    SELECT split_product(a.old_units) AS old_units,split_product(a.new_units) AS new_units
    FROM corporate_action a WHERE a.instrument_id=i.id AND a.ex_date>prev.quote_date AND a.ex_date<=q.quote_date
) change;

CREATE OR REPLACE FUNCTION stocks_with_falling_pe(r_owner uuid,r_portfolio varchar,r_from date,r_to date,r_source varchar,adjusted boolean DEFAULT false)
RETURNS TABLE(instrument_id varchar,feed_id bigint,currency varchar,pe_before numeric,pe_after numeric,close_before numeric,close_after numeric)
LANGUAGE sql STABLE AS $$
    WITH holdings AS (
        SELECT e.instrument_id FROM portfolio p
        CROSS JOIN LATERAL portfolio_events(p.id,r_to) e
        WHERE p.owner_id=r_owner AND p.id=r_portfolio AND e.type IN ('BUY','SELL','SPLIT')
        GROUP BY e.instrument_id HAVING bool_and(e.quantity IS NOT NULL)
            AND sum(CASE e.type WHEN 'SELL' THEN -e.quantity ELSE e.quantity END)>0
    )
    SELECT i.id,quotes.feed_id,quotes.currency,a.pe_ttm,b.pe_ttm,quotes.first_close,quotes.last_close
    FROM holdings h JOIN instrument i ON i.id=h.instrument_id AND i.kind='STOCK'
    JOIN valuation_data a ON a.instrument_id=i.id AND a.as_of_date=r_from AND a.source=r_source
    JOIN valuation_data b ON b.instrument_id=i.id AND b.as_of_date=r_to AND b.source=a.source
    JOIN LATERAL (
        SELECT x.feed_id,x.currency,
            CASE WHEN adjusted THEN x.adjusted_close ELSE split_adjusted_price(x.instrument_id,r_from,x.close_price) END first_close,
            CASE WHEN adjusted THEN y.adjusted_close ELSE split_adjusted_price(x.instrument_id,r_to,y.close_price) END last_close
        FROM instrument_price x JOIN market_price y ON y.feed_id=x.feed_id AND y.quote_date=r_to
        WHERE x.instrument_id=i.id AND x.quote_date=r_from
          AND (NOT adjusted OR (x.adjusted_close IS NOT NULL AND y.adjusted_close IS NOT NULL))
        ORDER BY x.priority,x.feed_id LIMIT 1
    ) quotes ON true
    WHERE r_from<r_to AND b.pe_ttm<a.pe_ttm AND quotes.last_close>quotes.first_close
$$;
