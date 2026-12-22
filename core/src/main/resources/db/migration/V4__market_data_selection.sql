-- A manual selection is a snapshot of the request, independent of the schedule.
ALTER TABLE market_data_pull ADD COLUMN selection jsonb;

-- A missing subscription pauses automatic imports on a new connection.
CREATE TABLE market_data_subscription (
    endpoint text PRIMARY KEY,
    selection jsonb NOT NULL,
    watermark timestamptz
);

-- Retain the previous schedule on services already in use.
INSERT INTO market_data_subscription(endpoint,selection,watermark)
SELECT endpoint,'{"all":true,"dataset":"ALL","instruments":[],"pairs":[],"currencies":[]}',watermark
FROM market_data_pull;
