CREATE TABLE price_alert (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    currency_id bigint NOT NULL REFERENCES currency,
    rule varchar(16) NOT NULL CHECK (rule IN ('AT_OR_ABOVE', 'AT_OR_BELOW', 'DRAWDOWN')),
    threshold numeric(38,18) NOT NULL CHECK (threshold > 0 AND (rule <> 'DRAWDOWN' OR threshold < 100)),
    basis_date date NOT NULL DEFAULT current_date,
    created_at timestamptz NOT NULL DEFAULT now(),
    checked_at timestamptz,
    quote_date date,
    close_price numeric(38,18),
    peak_price numeric(38,18),
    triggered_at timestamptz,
    CHECK (triggered_at IS NULL OR quote_date IS NOT NULL)
);
CREATE INDEX price_alert_owner ON price_alert (user_id, created_at DESC);
CREATE INDEX price_alert_active ON price_alert (instrument_id, currency_id) WHERE triggered_at IS NULL;

-- Only the newest quote on each feed is needed to detect a changed series.
CREATE FUNCTION price_alert_latest(asset varchar, denomination varchar)
RETURNS TABLE(quote_date date, close_price numeric) LANGUAGE sql STABLE AS $$
    SELECT q.quote_date, split_adjusted_price(asset, q.quote_date, q.close_price)
    FROM price_feed_details f
    CROSS JOIN LATERAL (
        SELECT p.quote_date, p.close_price FROM market_price p
        WHERE p.feed_id=f.feed_id AND p.quote_date<=current_date
        ORDER BY p.quote_date DESC LIMIT 1
    ) q
    WHERE f.instrument_id=asset AND f.currency=denomination
    ORDER BY q.quote_date DESC, f.priority, f.feed_id LIMIT 1
$$;

-- Include the previous 363 calendar days before filtering the window results.
-- A newly created alert starts with the latest close, never a historical hit.
CREATE FUNCTION price_alert_history(asset varchar, denomination varchar, first_day date)
RETURNS TABLE(quote_date date, close_price numeric, peak_price numeric) LANGUAGE sql STABLE AS $$
    WITH daily AS MATERIALIZED (
        SELECT p.quote_date, split_adjusted_price(asset, p.quote_date, p.close_price) AS price
        FROM preferred_instrument_price p
        WHERE p.instrument_id=asset AND p.currency=denomination
          AND p.quote_date BETWEEN first_day - 363 AND current_date
    ), peaks AS (
        SELECT d.*, max(d.price) OVER (ORDER BY d.quote_date
            RANGE BETWEEN INTERVAL '363 days' PRECEDING AND CURRENT ROW) AS peak
        FROM daily d
    )
    SELECT p.quote_date, p.price, p.peak FROM peaks p WHERE p.quote_date>=first_day
    ORDER BY p.quote_date
$$;
