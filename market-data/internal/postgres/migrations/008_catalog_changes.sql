-- +goose Up
-- Stamp existing records too, so the first delta after an upgrade can
-- deliver profiles that were missed by observation-only exports.
ALTER TABLE instrument ADD COLUMN catalog_updated_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE organization ADD COLUMN catalog_updated_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE currency ADD COLUMN catalog_updated_at timestamptz NOT NULL DEFAULT now();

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
CREATE TRIGGER feed_status AFTER UPDATE ON price_feed FOR EACH ROW
    WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION stamp_listing_change();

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
