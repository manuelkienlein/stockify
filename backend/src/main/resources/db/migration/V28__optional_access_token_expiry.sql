-- Explicit NULL means unlimited. Omission still creates a time-limited key.
ALTER TABLE access_token
    ALTER COLUMN expires_at DROP NOT NULL,
    ALTER COLUMN expires_at SET DEFAULT (now() + interval '30 days');
