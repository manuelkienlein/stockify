CREATE TABLE stockify_user (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    password_hash varchar(256) NOT NULL,
    role varchar(10) NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio(id) DEFERRABLE INITIALLY DEFERRED,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE portfolio ADD COLUMN owner_id uuid REFERENCES stockify_user (id);
CREATE INDEX portfolio_owner_idx ON portfolio (owner_id);

CREATE TABLE stockify_session (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    user_id uuid NOT NULL REFERENCES stockify_user (id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);
CREATE INDEX stockify_session_expiry_idx ON stockify_session (expires_at);

ALTER TABLE market_price ADD COLUMN owner_id uuid REFERENCES stockify_user (id);
ALTER TABLE market_price DROP CONSTRAINT market_price_pkey;
ALTER TABLE market_price ADD CONSTRAINT market_price_scope_unique
    UNIQUE NULLS NOT DISTINCT (instrument_id, quote_date, source, currency, owner_id);
ALTER TABLE market_price ADD CONSTRAINT market_price_manual_scope
    CHECK (owner_id IS NULL OR source = 'MANUAL');
