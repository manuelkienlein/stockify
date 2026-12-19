-- The worker must see the expired lease, so this test commits synthetic data.
\set ON_ERROR_STOP on
\set ci false
\getenv ci GITHUB_ACTIONS
\if :ci
\else
DO $$
BEGIN
    IF current_database() !~ '^stockify_test_' THEN
        RAISE EXCEPTION 'Use a disposable stockify_test_* database';
    END IF;
END $$;
\endif

DO $$
DECLARE
    job uuid := gen_random_uuid();
    deadline timestamptz;
    outcomes jsonb;
BEGIN
    INSERT INTO market_sync_run (id, mode, scheduled, sync_source, lease_id, lease_until)
    VALUES (job, 'PRICES', true, 'DIRECT', gen_random_uuid(), now() - interval '1 minute');
    -- Missing catalogue IDs prevent external provider calls.
    INSERT INTO market_sync_item (run_id, position, instrument_id, mapping_hash, state, saved)
    VALUES (job, 0, 'ci-completed', repeat('a',64), 'SAVED', 17),
           (job, 1, 'ci-interrupted', repeat('b',64), NULL, 0),
           (job, 2, 'ci-pending', repeat('c',64), NULL, 0);
    COMMIT;

    deadline := clock_timestamp() + interval '25 seconds';
    LOOP
        EXIT WHEN EXISTS (SELECT FROM market_sync_run WHERE id=job AND state='FINISHED');
        IF clock_timestamp() >= deadline THEN
            RAISE EXCEPTION 'Worker did not finish interrupted job %', job;
        END IF;
        PERFORM pg_sleep(0.25);
    END LOOP;

    SELECT jsonb_agg(jsonb_build_array(state, saved, interruptions) ORDER BY position)
    INTO outcomes FROM market_sync_item WHERE run_id=job;
    IF outcomes IS DISTINCT FROM '[["SAVED",17,0],["FAILED",0,1],["FAILED",0,0]]'::jsonb THEN
        RAISE EXCEPTION 'Unexpected outcomes for job %: %', job, outcomes;
    END IF;
END $$;
