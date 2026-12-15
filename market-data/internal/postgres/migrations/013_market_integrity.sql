-- +goose Up
-- Do not guess which observation or subscription was intended on conflicts.
CREATE UNIQUE INDEX exchange_rate_pair_day ON exchange_rate
    (least(base_currency,quote_currency),greatest(base_currency,quote_currency),source,rate_date);
CREATE UNIQUE INDEX price_feed_active ON price_feed(listing_id,provider) WHERE enabled;

-- Restore exactly what was entered, never invert a rounded inverse.
ALTER TABLE exchange_rate ADD CONSTRAINT manual_rate_direction
    CHECK (manual_eur_per_unit IS NULL OR base_currency='EUR');
UPDATE exchange_rate SET base_currency=quote_currency,quote_currency=base_currency,
    rate=manual_eur_per_unit,manual_eur_per_unit=NULL,updated_at=now()
WHERE manual_eur_per_unit IS NOT NULL;
ALTER TABLE exchange_rate DROP COLUMN manual_eur_per_unit,
    ADD CONSTRAINT exchange_rate_source CHECK (source='MANUAL' OR (source='ECB' AND base_currency='EUR'));
-- Republish native ECB values to delta consumers and annual archives.
UPDATE exchange_rate SET updated_at=now() WHERE source='ECB';
DELETE FROM archive_checkpoint WHERE destination LIKE '%:fx';

ALTER TABLE instrument ADD CONSTRAINT instrument_isin_format CHECK (isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$');
ALTER TABLE listing ADD CONSTRAINT listing_identifiers CHECK (
    exchange_mic ~ '^[A-Z0-9]{4}$' AND symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,39}$'
);
ALTER TABLE price_feed ADD CONSTRAINT price_provider CHECK (
    (provider='MANUAL' AND provider_symbol=listing_id::text)
    OR (provider='EODHD' AND provider_symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$')
);

-- Check current subscriptions once. Future mappings are validated by the
-- catalog and import paths before a feed can replace a working one.
-- +goose StatementBegin
DO $$
DECLARE invalid_feed bigint;
BEGIN
    SELECT f.id INTO invalid_feed FROM price_feed f
    JOIN listing l ON l.id=f.listing_id JOIN instrument i ON i.id=l.instrument_id
    WHERE f.provider='EODHD' AND f.enabled
      AND (i.asset_code IS NOT NULL OR f.provider_symbol LIKE '%.CC')
      AND f.provider_symbol IS DISTINCT FROM i.asset_code||'-'||l.currency||'.CC'
    LIMIT 1;
    IF invalid_feed IS NOT NULL THEN
        RAISE EXCEPTION 'Crypto pair does not match listing for active price feed %',invalid_feed;
    END IF;
END $$;
-- +goose StatementEnd
ALTER TABLE fundamentals_source ADD CONSTRAINT fundamentals_provider CHECK (
    provider='EODHD' AND provider_symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$'
);
ALTER TABLE provider_usage ADD CONSTRAINT usage_provider CHECK (provider='EODHD');
ALTER TABLE daily_price ADD CONSTRAINT price_range CHECK (
    trading_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
    AND greatest(open,high,low,close,adjusted_close,volume)<1e20
    AND greatest(min_scale(open),min_scale(high),min_scale(low),min_scale(close),
                 min_scale(adjusted_close),min_scale(volume))<=18
);
ALTER TABLE financial_report ADD CONSTRAINT finite_figures CHECK (
    greatest(abs(revenue),abs(operating_income),abs(net_income),abs(total_assets),
             abs(free_cash_flow),abs(eps))<1e20
);

CREATE INDEX exchange_rate_quote ON exchange_rate(quote_currency);
CREATE INDEX financial_report_currency ON financial_report(currency);
CREATE INDEX listing_currency ON listing(currency);
CREATE INDEX provider_profile_organization ON provider_profile(organization_id);
-- Include deferred runs for foreign-key checks.
DROP INDEX sync_run_instrument;
CREATE INDEX sync_run_instrument ON sync_run(instrument_id,dataset,started_at DESC)
    WHERE instrument_id IS NOT NULL;
