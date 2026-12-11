CREATE TABLE portfolio (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9-]*$'),
    name varchar(160) NOT NULL CHECK (btrim(name) <> ''),
    base_currency varchar(3) NOT NULL CHECK (base_currency = 'EUR'),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE instrument (
    id varchar(96) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9._-]*$'),
    isin varchar(12) CHECK (isin IS NULL OR isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    symbol varchar(40) NOT NULL CHECK (btrim(symbol) <> ''),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    kind varchar(20) NOT NULL CHECK (kind IN ('STOCK', 'ETF', 'BOND_ETF', 'FUND', 'CRYPTO')),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    sector varchar(100),
    country varchar(80),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX instrument_isin_unique ON instrument (isin) WHERE isin IS NOT NULL;

CREATE TABLE import_batch (
    id uuid PRIMARY KEY,
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    source varchar(20) NOT NULL CHECK (source IN ('TRADE_REPUBLIC', 'CSV')),
    filename varchar(255) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    inserted_count integer NOT NULL CHECK (inserted_count >= 0),
    duplicate_count integer NOT NULL CHECK (duplicate_count >= 0),
    conflict_count integer NOT NULL CHECK (conflict_count >= 0),
    UNIQUE (portfolio_id, id)
);

CREATE INDEX import_batch_portfolio_received ON import_batch (portfolio_id, received_at DESC);

CREATE TABLE ledger_entry (
    id uuid PRIMARY KEY,
    sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    instrument_id varchar(96) REFERENCES instrument (id),
    booking_date date NOT NULL CHECK (booking_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    booked_at timestamptz,
    type varchar(20) NOT NULL CHECK (type IN ('BUY', 'SELL', 'DIVIDEND', 'INTEREST', 'DEPOSIT', 'WITHDRAWAL', 'FEE', 'TAX', 'TAX_REFUND', 'SPLIT')),
    amount numeric(38, 18) NOT NULL CHECK (amount >= 0),
    fee numeric(38, 18) NOT NULL CHECK (fee >= 0),
    quantity numeric(38, 18),
    unit_price numeric(38, 18),
    currency varchar(3) NOT NULL CHECK (currency = 'EUR'),
    source varchar(20) NOT NULL CHECK (source IN ('MANUAL', 'TRADE_REPUBLIC', 'CSV')),
    external_reference varchar(255),
    note varchar(500),
    import_batch_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    voided_at timestamptz,
    CONSTRAINT ledger_entry_import_batch_fk FOREIGN KEY (portfolio_id, import_batch_id) REFERENCES import_batch (portfolio_id, id),
    CONSTRAINT ledger_entry_source_reference CHECK (
        (source = 'MANUAL' AND import_batch_id IS NULL)
        OR (source <> 'MANUAL' AND external_reference IS NOT NULL AND btrim(external_reference) <> '' AND import_batch_id IS NOT NULL)
    ),
    CONSTRAINT ledger_entry_type_amount CHECK (
        CASE
            WHEN type IN ('BUY', 'SELL') THEN instrument_id IS NOT NULL AND quantity IS NOT NULL AND quantity > 0
                AND unit_price IS NOT NULL AND unit_price > 0 AND amount > 0
            WHEN type = 'SPLIT' THEN instrument_id IS NOT NULL AND quantity IS NOT NULL AND quantity <> 0
                AND unit_price IS NULL AND amount = 0 AND fee = 0
            WHEN type = 'DIVIDEND' THEN instrument_id IS NOT NULL AND quantity IS NULL AND unit_price IS NULL AND amount > 0
            ELSE quantity IS NULL AND unit_price IS NULL AND amount > 0
        END
    )
);

CREATE UNIQUE INDEX ledger_entry_active_reference
    ON ledger_entry (portfolio_id, source, external_reference) WHERE voided_at IS NULL AND external_reference IS NOT NULL;

CREATE INDEX ledger_entry_active_chronology
    ON ledger_entry (portfolio_id, booking_date, booked_at, sequence) WHERE voided_at IS NULL;

CREATE INDEX ledger_entry_active_instrument
    ON ledger_entry (portfolio_id, instrument_id, booking_date) WHERE voided_at IS NULL AND instrument_id IS NOT NULL;

CREATE TABLE market_price (
    instrument_id varchar(96) NOT NULL REFERENCES instrument (id),
    quote_date date NOT NULL CHECK (quote_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    source varchar(64) NOT NULL CHECK (btrim(source) <> ''),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    open_price numeric(38, 18) CHECK (open_price > 0),
    high_price numeric(38, 18) CHECK (high_price > 0),
    low_price numeric(38, 18) CHECK (low_price > 0),
    close_price numeric(38, 18) NOT NULL CHECK (close_price > 0),
    volume numeric(38, 18) CHECK (volume >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, quote_date, source, currency),
    CHECK ((open_price IS NULL AND high_price IS NULL AND low_price IS NULL)
        OR (open_price IS NOT NULL AND high_price IS NOT NULL AND low_price IS NOT NULL)),
    CHECK (high_price >= low_price AND high_price >= close_price AND high_price >= open_price),
    CHECK (low_price <= close_price AND low_price <= open_price)
);

CREATE TABLE watchlist_entry (
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    instrument_id varchar(96) NOT NULL REFERENCES instrument (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (portfolio_id, instrument_id)
);
