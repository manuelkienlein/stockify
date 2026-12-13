-- Keep every existing restriction until that key expires or is revoked.
ALTER TABLE access_token ALTER COLUMN scope DROP NOT NULL;
ALTER TABLE access_token ADD COLUMN role varchar(10) NOT NULL DEFAULT 'USER'
    CHECK (role IN ('USER', 'ADMIN'));

UPDATE access_token SET role = 'ADMIN' WHERE scope IN ('CATALOG_WRITE', 'USER_ADMIN');

COMMENT ON COLUMN access_token.scope IS 'Additional restriction on pre-V26 keys only.';
