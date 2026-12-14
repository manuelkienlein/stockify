-- Never grant broader privileges to a restricted key on upgrade.
UPDATE access_token SET expires_at = statement_timestamp()
WHERE scope IS NOT NULL AND expires_at > statement_timestamp();

ALTER TABLE access_token DROP COLUMN scope;
