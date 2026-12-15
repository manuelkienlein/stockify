-- +goose Up
-- Keep historical job outcomes within the public error codes.
UPDATE sync_job SET error_code='sync_failed' WHERE error_code='archive_failed';
ALTER TABLE sync_job DROP COLUMN archive_failed;
DROP TABLE archive_checkpoint;
