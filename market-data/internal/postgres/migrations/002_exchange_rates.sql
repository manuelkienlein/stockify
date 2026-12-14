-- +goose Up
-- Keep the provider's original direction. Only the Stockify export inverts it.
CREATE TABLE exchange_rate (
    base_currency text NOT NULL CHECK (base_currency ~ '^[A-Z]{3}$'),
    quote_currency text NOT NULL CHECK (quote_currency ~ '^[A-Z]{3}$'),
    rate_date date NOT NULL CHECK (rate_date BETWEEN '1900-01-01' AND '2100-12-31'),
    source text NOT NULL,
    rate numeric NOT NULL CHECK (rate > 0 AND rate < 1e18 AND min_scale(rate) <= 18),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (base_currency <> quote_currency),
    PRIMARY KEY (base_currency, quote_currency, source, rate_date)
);
CREATE INDEX exchange_rate_updated ON exchange_rate(updated_at);

ALTER TABLE sync_run ALTER COLUMN feed_id DROP NOT NULL;
ALTER TABLE sync_run ADD COLUMN dataset text NOT NULL DEFAULT 'prices';
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset='prices' AND feed_id IS NOT NULL) OR (dataset='fx' AND feed_id IS NULL)
);
