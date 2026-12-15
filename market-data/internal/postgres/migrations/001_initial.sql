-- +goose Up

-- Keep the marker even if the operator empties the catalog after setup.
CREATE TABLE catalog_initialization (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton)
);

CREATE TABLE currency (
    code text PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    name varchar(100) NOT NULL DEFAULT '',
    fx_enabled boolean NOT NULL DEFAULT false CHECK (code <> 'EUR' OR NOT fx_enabled),
    catalog_updated_at timestamptz NOT NULL DEFAULT now()
);

-- The ECB base is required even when both seed files contain only headers.
INSERT INTO currency (code) VALUES ('EUR');

CREATE TABLE organization (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name varchar(200) NOT NULL UNIQUE CHECK (btrim(name) <> ''),
    sec_cik text UNIQUE CHECK (sec_cik ~ '^[0-9]{10}$' AND sec_cik <> '0000000000'),
    country_code text CHECK (country_code ~ '^[A-Z]{2}$'),
    industry_name varchar(100),
    description text,
    website text,
    catalog_updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE instrument (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    isin text UNIQUE,
    name text NOT NULL,
    kind text NOT NULL DEFAULT 'STOCK' CHECK (kind IN ('STOCK', 'ETF', 'BOND_ETF', 'FUND', 'ETC', 'CRYPTO')),
    organization_id bigint REFERENCES organization,
    country_code text CHECK (country_code ~ '^[A-Z]{2}$'),
    sector_code text CHECK (sector_code ~ '^[A-Z][A-Z0-9_]{0,99}$'),
    description text,
    benchmark varchar(200),
    expense_ratio_pct numeric CHECK (expense_ratio_pct BETWEEN 0 AND 100 AND scale(expense_ratio_pct) <= 5),
    distribution text CHECK (distribution IN ('ACCUMULATING', 'DISTRIBUTING')),
    replication varchar(100),
    catalog_updated_at timestamptz NOT NULL DEFAULT now(),
    asset_code text,
    CONSTRAINT instrument_isin_format CHECK (isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    CONSTRAINT instrument_identity CHECK (
        (isin IS NOT NULL AND asset_code IS NULL) OR
        (isin IS NULL AND kind = 'CRYPTO' AND asset_code IS NOT NULL AND asset_code ~ '^[A-Z0-9][A-Z0-9.-]{0,15}$')
    ),
    CONSTRAINT fund_details CHECK (
        kind IN ('ETF', 'BOND_ETF', 'FUND') OR num_nonnulls(benchmark, expense_ratio_pct, distribution, replication) = 0
    )
);

-- Native coins and securities have separate identifier namespaces.
CREATE FUNCTION instrument_key(isin text, asset_code text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    RETURN coalesce(isin, 'crypto:' || asset_code);

CREATE UNIQUE INDEX instrument_key_idx ON instrument (instrument_key(isin, asset_code));
CREATE INDEX instrument_organization ON instrument (organization_id);

CREATE TABLE listing (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instrument_id bigint NOT NULL REFERENCES instrument,
    symbol text NOT NULL,
    exchange_mic text NOT NULL,
    currency text NOT NULL REFERENCES currency (code),
    UNIQUE (instrument_id, exchange_mic, symbol, currency),
    CONSTRAINT listing_identifiers CHECK (
        exchange_mic ~ '^[A-Z0-9]{4}$' AND symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,39}$'
    )
);

CREATE INDEX listing_currency ON listing (currency);

-- Price sources and observations
CREATE TABLE price_feed (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES listing,
    provider text NOT NULL,
    provider_symbol text NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    sync_interval text NOT NULL DEFAULT 'DAILY' CHECK (sync_interval IN ('DAILY', 'WEEKLY', 'MONTHLY', 'MANUAL')),
    last_attempt_at timestamptz,
    last_success_at timestamptz,
    next_sync_at timestamptz,
    consecutive_failures integer NOT NULL DEFAULT 0,
    UNIQUE (provider, provider_symbol),
    CONSTRAINT price_provider CHECK (
        (provider = 'MANUAL' AND provider_symbol = listing_id::text) OR
        (provider = 'EODHD' AND provider_symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$')
    )
);

CREATE UNIQUE INDEX price_feed_active ON price_feed (listing_id, provider) WHERE enabled;
CREATE INDEX price_feed_listing_provider ON price_feed (listing_id, provider, id);
CREATE INDEX price_feed_due ON price_feed (next_sync_at, last_attempt_at, id)
    WHERE provider = 'EODHD' AND enabled AND sync_interval <> 'MANUAL';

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
    CHECK (low <= least(open, close) AND high >= greatest(open, close)),
    CONSTRAINT price_range CHECK (
        trading_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
        AND greatest(open, high, low, close, adjusted_close, volume) < 1e20
        AND greatest(min_scale(open), min_scale(high), min_scale(low), min_scale(close),
                     min_scale(adjusted_close), min_scale(volume)) <= 18
    )
);

CREATE INDEX daily_price_updated ON daily_price (updated_at);
CREATE INDEX daily_price_date ON daily_price (trading_date);

-- Splits apply to all listings of an instrument.
CREATE TABLE corporate_action (
    instrument_id bigint NOT NULL REFERENCES instrument,
    ex_date date NOT NULL CHECK (ex_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    new_units integer NOT NULL CHECK (new_units > 0),
    old_units integer NOT NULL CHECK (old_units > 0 AND old_units <> new_units),
    source text NOT NULL CHECK (source IN ('MANUAL', 'EODHD')),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, ex_date)
);

CREATE INDEX corporate_action_changes ON corporate_action (updated_at);

-- Multiply the integer sides separately so successive splits round only once.
CREATE AGGREGATE split_product(numeric) (SFUNC = numeric_mul, STYPE = numeric, INITCOND = '1');

-- Resume historical updates after a quota stop.
CREATE TABLE price_refresh (
    feed_id bigint NOT NULL REFERENCES price_feed ON DELETE CASCADE,
    effective_date date NOT NULL,
    through_date date NOT NULL,
    PRIMARY KEY (feed_id, effective_date)
);

-- Preserve the original direction and precision of each currency pair.
CREATE TABLE exchange_rate (
    base_currency text NOT NULL REFERENCES currency (code) CHECK (base_currency ~ '^[A-Z]{3}$'),
    quote_currency text NOT NULL REFERENCES currency (code) CHECK (quote_currency ~ '^[A-Z]{3}$'),
    rate_date date NOT NULL CHECK (rate_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    source text NOT NULL,
    rate numeric NOT NULL CHECK (rate > 0 AND rate < 1e18 AND min_scale(rate) <= 18),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (base_currency, quote_currency, source, rate_date),
    CHECK (base_currency <> quote_currency),
    CONSTRAINT exchange_rate_source CHECK (source = 'MANUAL' OR (source = 'ECB' AND base_currency = 'EUR'))
);

CREATE UNIQUE INDEX exchange_rate_pair_day ON exchange_rate
    (least(base_currency, quote_currency), greatest(base_currency, quote_currency), source, rate_date);
CREATE INDEX exchange_rate_quote ON exchange_rate (quote_currency);
CREATE INDEX exchange_rate_updated ON exchange_rate (updated_at);
CREATE INDEX exchange_rate_date ON exchange_rate (rate_date);

-- Company profiles and fundamental data
CREATE TABLE provider_profile (
    instrument_id bigint NOT NULL REFERENCES instrument,
    provider text NOT NULL CHECK (provider IN ('sec', 'eodhd')),
    profile jsonb NOT NULL,
    checked_at timestamptz NOT NULL DEFAULT now(),
    organization_id bigint REFERENCES organization ON DELETE SET NULL,
    PRIMARY KEY (instrument_id, provider)
);

CREATE INDEX provider_profile_organization ON provider_profile (organization_id);

-- SEC uses organization.sec_cik independently of EODHD subscriptions.
CREATE TABLE fundamentals_source (
    instrument_id bigint NOT NULL REFERENCES instrument ON DELETE CASCADE,
    provider text NOT NULL,
    provider_symbol text NOT NULL CHECK (provider_symbol <> ''),
    enabled boolean NOT NULL DEFAULT true,
    PRIMARY KEY (instrument_id, provider),
    UNIQUE (provider, provider_symbol),
    CONSTRAINT fundamentals_provider CHECK (
        provider = 'EODHD' AND provider_symbol ~ '^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$'
    )
);

CREATE TABLE financial_report (
    instrument_id bigint NOT NULL REFERENCES instrument,
    source text NOT NULL CHECK (source = 'MANUAL' OR source ~ '^(SEC\.[0-9]{10}|EODHD\.[A-Z0-9._-]+)$'),
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period text NOT NULL CHECK (fiscal_period IN ('FY', 'Q1', 'Q2', 'Q3', 'Q4')),
    currency text NOT NULL REFERENCES currency (code) CHECK (currency ~ '^[A-Z]{3}$'),
    period_start date,
    period_end date NOT NULL CHECK (period_end BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    published_on date,
    revenue numeric(38,18) CHECK (revenue >= 0),
    operating_income numeric(38,18),
    net_income numeric(38,18),
    total_assets numeric(38,18) CHECK (total_assets >= 0),
    free_cash_flow numeric(38,18),
    eps numeric(38,18),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, source, fiscal_year, fiscal_period, currency),
    CHECK (period_start <= period_end AND published_on >= period_end),
    CHECK (num_nonnulls(revenue, operating_income, net_income, total_assets, free_cash_flow, eps) > 0),
    CONSTRAINT finite_figures CHECK (
        greatest(abs(revenue), abs(operating_income), abs(net_income), abs(total_assets),
                 abs(free_cash_flow), abs(eps)) < 1e20
    )
);

CREATE INDEX financial_report_date ON financial_report (period_end);
CREATE INDEX financial_report_updated ON financial_report (updated_at);
CREATE INDEX financial_report_currency ON financial_report (currency);

-- Shared provider budget and durable synchronization jobs
CREATE TABLE provider_usage (
    provider text PRIMARY KEY,
    usage_date date NOT NULL,
    calls integer NOT NULL DEFAULT 0,
    requests timestamptz[] NOT NULL DEFAULT '{}',
    blocked_until timestamptz,
    remote_daily integer,
    remote_checked_at timestamptz,
    price_units integer NOT NULL DEFAULT 0,
    fundamental_units integer NOT NULL DEFAULT 0,
    CONSTRAINT usage_provider CHECK (provider = 'EODHD')
);

INSERT INTO provider_usage (provider, usage_date) VALUES ('EODHD', CURRENT_DATE);

CREATE TABLE sync_job (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scope text NOT NULL CHECK (scope IN ('prices', 'fx', 'sec', 'eodhd')),
    origin text NOT NULL CHECK (origin IN ('api', 'cli', 'cron')),
    request jsonb NOT NULL,
    status text NOT NULL CHECK (status IN ('queued', 'running', 'ok', 'failed', 'partial', 'cancelled', 'deferred')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    finished_at timestamptz,
    error_code text,
    cancel_requested boolean NOT NULL DEFAULT false,
    planned integer NOT NULL DEFAULT 0,
    -- Totals from expired sync_run records, counted until the job expires.
    pruned_runs integer NOT NULL DEFAULT 0,
    pruned_failed_runs integer NOT NULL DEFAULT 0,
    pruned_rows_written bigint NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX sync_job_active ON sync_job (scope) WHERE status IN ('queued', 'running');
CREATE INDEX sync_job_history ON sync_job (scope, finished_at DESC)
    WHERE finished_at IS NOT NULL AND started_at IS NOT NULL;
CREATE INDEX sync_job_queue ON sync_job (id) WHERE status = 'queued';
CREATE INDEX sync_job_finished ON sync_job (finished_at) WHERE finished_at IS NOT NULL;

CREATE TABLE sync_run (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    feed_id bigint REFERENCES price_feed,
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    status text NOT NULL CHECK (status IN ('running', 'ok', 'failed', 'deferred')),
    rows_written integer NOT NULL DEFAULT 0,
    dataset text NOT NULL DEFAULT 'prices',
    instrument_id bigint REFERENCES instrument,
    job_id bigint REFERENCES sync_job,
    CONSTRAINT sync_run_dataset CHECK (
        (dataset = 'prices' AND feed_id IS NOT NULL AND instrument_id IS NULL) OR
        (dataset IN ('sec', 'eodhd') AND instrument_id IS NOT NULL) OR
        (dataset = 'fx' AND feed_id IS NULL AND instrument_id IS NULL)
    )
);

CREATE INDEX sync_run_feed ON sync_run (feed_id) WHERE feed_id IS NOT NULL;
CREATE INDEX sync_run_instrument ON sync_run (instrument_id, dataset, started_at DESC)
    WHERE instrument_id IS NOT NULL;
CREATE INDEX sync_run_job ON sync_run (job_id, id);
CREATE INDEX sync_run_finished ON sync_run (finished_at) WHERE finished_at IS NOT NULL;

-- Manual values take precedence over provider defaults.
CREATE VIEW instrument_details AS
SELECT i.id, i.isin, i.asset_code, i.kind, i.organization_id, i.description, i.benchmark, i.expense_ratio_pct,
       i.distribution, i.replication, i.catalog_updated_at,
       coalesce(nullif(i.name,''), e.profile->>'name', s.profile->>'name',
                (SELECT symbol FROM listing WHERE instrument_id=i.id ORDER BY id LIMIT 1), i.isin) AS name,
       coalesce(i.country_code, e.profile->>'countryCode', s.profile->>'countryCode') AS country_code,
       coalesce(i.sector_code, e.profile->>'sectorCode', s.profile->>'sectorCode') AS sector_code
FROM instrument i
LEFT JOIN provider_profile e ON i.kind='STOCK' AND e.instrument_id=i.id AND e.provider='eodhd'
LEFT JOIN provider_profile s ON i.kind='STOCK' AND s.instrument_id=i.id AND s.provider='sec';

-- Share issuer defaults across share classes. The last nonempty value wins,
-- with EODHD taking precedence over SEC and manual fields over both.
CREATE VIEW organization_details AS
SELECT o.id, o.name, o.sec_cik, o.catalog_updated_at,
       coalesce(o.country_code, d.fields->>'countryCode') AS country_code,
       coalesce(o.industry_name, d.fields->>'industryName') AS industry_name,
       coalesce(o.description, d.fields->>'description') AS description,
       coalesce(o.website, d.fields->>'website') AS website
FROM organization o LEFT JOIN (
    SELECT p.organization_id, jsonb_object_agg(k.key, k.value ORDER BY p.provider DESC, p.checked_at, p.instrument_id) AS fields
    FROM provider_profile p JOIN instrument i ON i.id=p.instrument_id AND i.organization_id=p.organization_id
    CROSS JOIN LATERAL jsonb_each(p.profile->'organization') k
    WHERE i.kind='STOCK'
    GROUP BY p.organization_id
) d ON d.organization_id=o.id;

-- Catalog revisions for incremental exports
-- +goose StatementBegin
CREATE FUNCTION stamp_catalog_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.catalog_updated_at := now();
    RETURN NEW;
END $$;
-- +goose StatementEnd
CREATE TRIGGER stamp_instrument BEFORE UPDATE ON instrument FOR EACH ROW
    WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION stamp_catalog_change();
CREATE TRIGGER stamp_organization BEFORE UPDATE ON organization FOR EACH ROW
    WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION stamp_catalog_change();
CREATE TRIGGER stamp_currency BEFORE UPDATE ON currency FOR EACH ROW
    WHEN (OLD.name IS DISTINCT FROM NEW.name) EXECUTE FUNCTION stamp_catalog_change();

-- The representative listing may change when a mapping is replaced or
-- removed. Keep that information on the parent even after a deletion.
-- +goose StatementBegin
CREATE FUNCTION stamp_listing_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target bigint;
BEGIN
    IF TG_TABLE_NAME='listing' THEN
        target := coalesce(NEW.instrument_id,OLD.instrument_id);
    ELSE
        SELECT instrument_id INTO target FROM listing WHERE id=coalesce(NEW.listing_id,OLD.listing_id);
    END IF;
    UPDATE instrument SET catalog_updated_at=now() WHERE id=target AND catalog_updated_at<>now();
    RETURN NULL;
END $$;
-- +goose StatementEnd
CREATE TRIGGER listing_change AFTER INSERT OR DELETE ON listing
    FOR EACH ROW EXECUTE FUNCTION stamp_listing_change();
CREATE TRIGGER feed_change AFTER INSERT OR DELETE ON price_feed
    FOR EACH ROW EXECUTE FUNCTION stamp_listing_change();

-- Scheduling and job progress must not invalidate catalog exports.
CREATE TRIGGER feed_status AFTER UPDATE OF enabled,provider_symbol ON price_feed FOR EACH ROW
    WHEN ((OLD.enabled,OLD.provider_symbol) IS DISTINCT FROM (NEW.enabled,NEW.provider_symbol))
    EXECUTE FUNCTION stamp_listing_change();

-- Issuer defaults from a provider profile are shared by all share classes.
-- +goose StatementBegin
CREATE FUNCTION stamp_profile_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE instrument SET catalog_updated_at=now() WHERE id=NEW.instrument_id;
    UPDATE organization SET catalog_updated_at=now() WHERE id IN (NEW.organization_id,OLD.organization_id);
    RETURN NULL;
END $$;
-- +goose StatementEnd
CREATE TRIGGER profile_change AFTER INSERT OR UPDATE ON provider_profile
    FOR EACH ROW EXECUTE FUNCTION stamp_profile_change();

-- +goose StatementBegin
CREATE FUNCTION stamp_issuer_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE organization SET catalog_updated_at=now() WHERE id IN (OLD.organization_id,NEW.organization_id);
    RETURN NULL;
END $$;
-- +goose StatementEnd
CREATE TRIGGER issuer_change AFTER UPDATE OF organization_id,kind ON instrument FOR EACH ROW
    WHEN (OLD.organization_id IS DISTINCT FROM NEW.organization_id OR OLD.kind IS DISTINCT FROM NEW.kind)
    EXECUTE FUNCTION stamp_issuer_change();
