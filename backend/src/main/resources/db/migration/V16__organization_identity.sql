-- Keep every conflicting legacy claim separate. A shared CIK alone cannot
-- tell us which issuer owns the identifier or whether two issuers should merge.
LOCK TABLE organization IN ACCESS EXCLUSIVE MODE;
ALTER TABLE organization ADD COLUMN public_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid();
CREATE TABLE organization_cik_review (
    organization_id bigint PRIMARY KEY REFERENCES organization(id),
    legacy_cik varchar(10) NOT NULL
);
CREATE INDEX organization_cik_review_by_cik ON organization_cik_review(legacy_cik);
INSERT INTO organization_cik_review(organization_id,legacy_cik)
SELECT id,sec_cik FROM organization
WHERE sec_cik IN (
    SELECT sec_cik FROM organization WHERE sec_cik IS NOT NULL GROUP BY sec_cik HAVING count(*)>1
);

CREATE TABLE organization_identifier (
    organization_id bigint NOT NULL REFERENCES organization(id),
    scheme varchar(32) NOT NULL CHECK (scheme ~ '^[A-Z][A-Z0-9_]*$'),
    identifier varchar(128) NOT NULL CHECK (btrim(identifier)<>''),
    PRIMARY KEY (scheme,identifier),
    CHECK (scheme<>'SEC_CIK' OR (identifier ~ '^[0-9]{10}$' AND identifier<>'0000000000'))
);
-- A company has one SEC CIK. Other installations may have assigned their own
-- UUIDs before the catalogs were joined using the same CIK.
CREATE UNIQUE INDEX one_sec_cik_per_organization ON organization_identifier(organization_id) WHERE scheme='SEC_CIK';
INSERT INTO organization_identifier(organization_id,scheme,identifier)
SELECT o.id,'SEC_CIK',o.sec_cik FROM organization o
WHERE o.sec_cik IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM organization_cik_review r WHERE r.organization_id=o.id
);
-- Check the complete mapping before dropping the legacy field.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM organization o
        LEFT JOIN organization_identifier x ON x.organization_id=o.id AND x.scheme='SEC_CIK'
        LEFT JOIN organization_cik_review r ON r.organization_id=o.id
        WHERE o.sec_cik IS DISTINCT FROM coalesce(x.identifier,r.legacy_cik)
           OR (x.identifier IS NOT NULL AND r.legacy_cik IS NOT NULL)
    ) THEN
        RAISE EXCEPTION 'Incomplete transfer of legacy SEC identifiers';
    END IF;
END $$;
ALTER TABLE organization DROP COLUMN sec_cik;
CREATE VIEW organization_profile AS
    SELECT o.*,x.identifier AS sec_cik,r.legacy_cik AS pending_sec_cik FROM organization o
    LEFT JOIN organization_identifier x ON x.organization_id=o.id AND x.scheme='SEC_CIK'
    LEFT JOIN organization_cik_review r ON r.organization_id=o.id AND x.identifier IS NULL;

-- An explicit public ID identifies a particular organization across renames.
-- The name fallback is for old clients and v1 archives without a portable ID.
CREATE FUNCTION find_organization(uid uuid, label text, cik text) RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE
    by_id bigint;
    by_cik bigint;
    by_label bigint;
BEGIN
    SELECT id INTO by_id FROM organization WHERE public_id=uid;
    IF by_id IS NULL AND uid IS NOT NULL THEN
        SELECT organization_id INTO by_id FROM organization_identifier WHERE scheme='STOCKIFY_UUID' AND identifier=uid::text;
    END IF;
    SELECT organization_id INTO by_cik FROM organization_identifier WHERE scheme='SEC_CIK' AND identifier=cik;
    SELECT id INTO by_label FROM organization WHERE name=label;
    -- Unresolved claims are never a matching key for an import or a new issuer.
    IF by_id IS NULL AND by_cik IS NULL AND cik IS NOT NULL
        AND EXISTS (SELECT 1 FROM organization_profile WHERE pending_sec_cik=cik) THEN
        RAISE EXCEPTION 'Confirm the disputed SEC CIK on a specific issuer first' USING ERRCODE='23505';
    END IF;
    IF (by_id IS NOT NULL AND by_cik IS NOT NULL AND by_id<>by_cik)
        OR (by_label IS NOT NULL AND by_label<>coalesce(by_id,by_cik))
        OR (uid IS NOT NULL AND by_id IS NULL AND by_cik IS NULL AND by_label IS NOT NULL) THEN
        RAISE EXCEPTION 'Conflicting issuer identities' USING ERRCODE='23505';
    END IF;
    RETURN coalesce(by_id,by_cik,by_label);
END $$;
