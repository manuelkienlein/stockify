-- +goose Up
ALTER TABLE instrument ADD COLUMN kind text NOT NULL DEFAULT 'STOCK'
    CHECK (kind IN ('STOCK', 'ETF', 'BOND_ETF', 'FUND', 'ETC', 'CRYPTO'));
