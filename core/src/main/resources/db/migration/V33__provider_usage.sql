-- Only billable credits and provider-enforced pauses survive a restart.
-- Keys and plan limits belong to deployment configuration.
CREATE TABLE api_provider_usage (
    provider text PRIMARY KEY,
    utc_day date NOT NULL,
    credits_used integer NOT NULL CHECK (credits_used >= 0),
    blocked_until timestamptz
);

INSERT INTO api_provider_usage (provider, utc_day, credits_used, blocked_until)
SELECT 'EODHD', utc_day, calls_used, to_timestamp(nullif(blocked_until, 0) / 1000.0)
FROM api_eodhd_quota;

DROP TABLE api_eodhd_quota;
