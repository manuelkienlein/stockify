CREATE TABLE eodhd_quota (
    singleton boolean PRIMARY KEY CHECK (singleton),
    utc_day date NOT NULL,
    calls_used integer NOT NULL CHECK (calls_used >= 0),
    request_times bigint[] NOT NULL,
    blocked_until bigint NOT NULL
);

INSERT INTO eodhd_quota VALUES (true, (now() AT TIME ZONE 'UTC')::date, 0, '{}', 0);
