-- +goose Up
ALTER TABLE financial_report DROP CONSTRAINT financial_report_source_check;
ALTER TABLE financial_report ADD CONSTRAINT financial_report_source_check
    CHECK (source='MANUAL' OR source ~ '^(SEC\.[0-9]{10}|EODHD\.[A-Z0-9._-]+)$');

-- Preserve the exact input when converting a manual EUR-per-unit value
-- into foreign units per euro, which may have a repeating decimal expansion.
ALTER TABLE exchange_rate ADD COLUMN manual_eur_per_unit numeric(38,18)
    CHECK (manual_eur_per_unit IS NULL OR (source='MANUAL' AND manual_eur_per_unit>0));
