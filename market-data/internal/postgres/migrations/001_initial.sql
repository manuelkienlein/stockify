-- +goose Up
CREATE TABLE instrument (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    isin text NOT NULL UNIQUE,
    name text NOT NULL
);
CREATE TABLE listing (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instrument_id bigint NOT NULL REFERENCES instrument,
    symbol text NOT NULL,
    exchange_mic text NOT NULL,
    currency text NOT NULL,
    UNIQUE (instrument_id, exchange_mic, symbol, currency)
);
CREATE TABLE price_feed (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES listing,
    provider text NOT NULL,
    provider_symbol text NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    UNIQUE (provider, provider_symbol)
);
CREATE TABLE daily_price (
    feed_id bigint NOT NULL REFERENCES price_feed,
    trading_date date NOT NULL,
    open numeric CHECK (open > 0),
    high numeric CHECK (high > 0),
    low numeric CHECK (low > 0),
    close numeric NOT NULL CHECK (close > 0),
    adjusted_close numeric CHECK (adjusted_close > 0),
    volume numeric CHECK (volume >= 0),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (feed_id, trading_date),
    CHECK (num_nonnulls(open, high, low) IN (0, 3)),
    CHECK (low <= least(open, close) AND high >= greatest(open, close))
);
CREATE INDEX daily_price_updated ON daily_price(updated_at);
CREATE TABLE sync_run (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    feed_id bigint NOT NULL REFERENCES price_feed,
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    status text NOT NULL CHECK (status IN ('running','ok','failed','deferred')),
    rows_written integer NOT NULL DEFAULT 0,
    error_message text
);
CREATE INDEX sync_run_feed ON sync_run (feed_id, started_at DESC);
CREATE TABLE provider_usage (
    provider text PRIMARY KEY,
    usage_date date NOT NULL,
    calls integer NOT NULL DEFAULT 0,
    requests timestamptz[] NOT NULL DEFAULT '{}',
    blocked_until timestamptz
);
INSERT INTO provider_usage (provider, usage_date) VALUES ('EODHD', CURRENT_DATE);

-- Last successful normalized export, including retries after process restarts.
CREATE TABLE archive_checkpoint (
    destination text PRIMARY KEY,
    through_time timestamptz NOT NULL
);
