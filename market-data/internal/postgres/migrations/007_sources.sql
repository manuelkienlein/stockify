-- +goose Up
-- Explicit instrument mappings take precedence over the legacy price symbol.
-- SEC uses organization.sec_cik and does not require a symbol mapping.
CREATE TABLE fundamentals_source (
    instrument_id bigint NOT NULL REFERENCES instrument ON DELETE CASCADE,
    provider text NOT NULL,
    provider_symbol text NOT NULL CHECK (provider_symbol <> ''),
    enabled boolean NOT NULL DEFAULT true,
    PRIMARY KEY (instrument_id,provider),
    UNIQUE (provider,provider_symbol)
);

-- Target lookup and listing reads start at the instrument, then its listings.
CREATE INDEX price_feed_listing_provider ON price_feed (listing_id,provider,id);

ALTER TABLE sync_run ADD COLUMN instrument_id bigint REFERENCES instrument;
UPDATE sync_run r SET instrument_id=l.instrument_id
FROM price_feed f JOIN listing l ON l.id=f.listing_id
WHERE r.feed_id=f.id AND r.dataset IN ('sec','eodhd');
ALTER TABLE sync_run DROP CONSTRAINT sync_run_dataset;
-- Historical runs retain the feed used at the time.
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset='prices' AND feed_id IS NOT NULL AND instrument_id IS NULL) OR
    (dataset IN ('sec','eodhd') AND instrument_id IS NOT NULL) OR
    (dataset='fx' AND feed_id IS NULL AND instrument_id IS NULL)
);
CREATE INDEX sync_run_instrument ON sync_run (instrument_id,dataset,started_at DESC)
    WHERE instrument_id IS NOT NULL AND status <> 'deferred';
