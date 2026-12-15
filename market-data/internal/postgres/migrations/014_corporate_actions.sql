-- +goose Up
CREATE TABLE corporate_action (
    instrument_id bigint NOT NULL REFERENCES instrument,
    ex_date date NOT NULL CHECK (ex_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    kind text NOT NULL DEFAULT 'SPLIT' CHECK (kind='SPLIT'),
    new_units integer NOT NULL CHECK (new_units>0),
    old_units integer NOT NULL CHECK (old_units>0 AND old_units<>new_units),
    source text NOT NULL CHECK (source IN ('MANUAL','EODHD')),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id,ex_date)
);
CREATE INDEX corporate_action_changes ON corporate_action(updated_at);

-- Re-read affected historical bars in bounded chunks, even after a quota stop.
CREATE TABLE price_refresh (
    feed_id bigint NOT NULL REFERENCES price_feed ON DELETE CASCADE,
    effective_date date NOT NULL,
    through_date date NOT NULL,
    PRIMARY KEY (feed_id,effective_date)
);

-- Multiply the integer sides separately so successive splits round only once.
CREATE AGGREGATE split_product(numeric) (SFUNC=numeric_mul, STYPE=numeric, INITCOND='1');
