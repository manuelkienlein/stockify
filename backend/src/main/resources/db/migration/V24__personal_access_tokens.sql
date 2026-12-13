CREATE TABLE access_token (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    name varchar(80) NOT NULL CHECK (btrim(name) <> ''),
    scope varchar(32) NOT NULL CHECK (scope IN ('READ_ONLY', 'PORTFOLIO_WRITE', 'CATALOG_WRITE')),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at)
);
CREATE INDEX access_token_owner_idx ON access_token(user_id, expires_at);
