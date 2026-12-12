-- Only identifiers in organization_identifier are authoritative. Never promote
-- an unresolved legacy claim or merge issuers based on their old CIK.
DO $$
DECLARE
    unresolved bigint;
BEGIN
    SELECT count(*) INTO unresolved FROM organization_profile WHERE pending_sec_cik IS NOT NULL;
    IF unresolved > 0 THEN
        RAISE WARNING 'Retiring unconfirmed SEC CIK claims for % organizations. Their CIKs remain unset.', unresolved;
    END IF;
END $$;

DROP VIEW organization_profile;
DROP TABLE organization_cik_review;

CREATE VIEW organization_profile AS
    SELECT o.*,x.identifier AS sec_cik FROM organization o
    LEFT JOIN organization_identifier x ON x.organization_id=o.id AND x.scheme='SEC_CIK';

CREATE OR REPLACE FUNCTION find_organization(uid uuid, label text, cik text) RETURNS bigint LANGUAGE plpgsql STABLE AS $$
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
    IF (by_id IS NOT NULL AND by_cik IS NOT NULL AND by_id<>by_cik)
        OR (by_label IS NOT NULL AND by_label<>coalesce(by_id,by_cik))
        OR (uid IS NOT NULL AND by_id IS NULL AND by_cik IS NULL AND by_label IS NOT NULL) THEN
        RAISE EXCEPTION 'Conflicting issuer identities' USING ERRCODE='23505';
    END IF;
    RETURN coalesce(by_id,by_cik,by_label);
END $$;

-- Prefer the registered CIK. Without one, do not reuse a report source shared
-- with a different issuer, even when each issuer has only one historical CIK.
CREATE INDEX report_series_source ON report_series(source_id);
CREATE FUNCTION sec_source_cik(issuer bigint, sec_source_id bigint) RETURNS varchar LANGUAGE sql STABLE AS $$
    SELECT s.external_key
    FROM source_catalog s LEFT JOIN organization_profile o ON o.id=issuer
    WHERE s.id=sec_source_id AND s.provider='SEC'
      AND (issuer IS NULL OR o.sec_cik=s.external_key OR (
          o.sec_cik IS NULL AND NOT EXISTS (
              SELECT FROM organization_identifier WHERE scheme='SEC_CIK' AND identifier=s.external_key
          ) AND NOT EXISTS (
              SELECT FROM report_series r JOIN report_period p ON p.id=r.period_id
              WHERE r.source_id=s.id AND p.archived_at IS NULL AND p.organization_id<>issuer
          )
      ))
$$;

CREATE OR REPLACE FUNCTION record_report(
    asset varchar, company bigint, yr integer, fp varchar, ends date, published date,
    provider_source varchar, denomination varchar, payload jsonb, mode_name varchar,
    actor uuid DEFAULT NULL, documents text DEFAULT NULL, captured timestamptz DEFAULT NULL,
    expected bigint DEFAULT NULL
) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE
    owner_key bigint := company;
    provisional varchar;
    period_key bigint;
    starts date := (payload->>'period_start')::date;
    series_key bigint;
    src bigint := resolve_source(provider_source);
    cur bigint := resolve_currency(denomination);
    component text;
    target varchar;
    values_in jsonb;
    base_revision report_history%ROWTYPE;
    prior_revision report_history%ROWTYPE;
    has_metrics boolean := false;
    layer varchar;
    issue_date date;
    rev bigint;
    seq integer;
    written boolean := false;
BEGIN
    IF num_nonnulls(asset,company)<>1 OR published<ends OR mode_name NOT IN ('LEGACY','ZIP','PROVIDER','MANUAL') THEN
        RAISE EXCEPTION 'Invalid report metadata' USING ERRCODE='23514';
    END IF;
    IF mode_name<>'LEGACY' AND (ends NOT BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
        OR provider_source !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$' OR denomination !~ '^[A-Z]{3}$') THEN
        RAISE EXCEPTION 'Invalid report period or source' USING ERRCODE='23514';
    END IF;
    IF asset IS NOT NULL THEN
        SELECT CASE WHEN i.kind='STOCK' THEN i.issuer_id END INTO owner_key FROM instrument i WHERE i.id=asset FOR UPDATE;
        IF owner_key IS NULL THEN provisional:=asset; END IF;
    END IF;
    IF owner_key IS NOT NULL THEN
        PERFORM 1 FROM organization WHERE id=owner_key FOR UPDATE;
    END IF;
    IF mode_name='PROVIDER' AND provider_source LIKE 'SEC.%' AND sec_source_cik(owner_key,src) IS NULL THEN
        RAISE EXCEPTION 'SEC identifier has changed' USING ERRCODE='P0001';
    END IF;
    IF EXISTS (
        SELECT FROM report_period p JOIN report_series s ON s.period_id=p.id
        WHERE p.organization_id IS NOT DISTINCT FROM owner_key AND p.unassigned_instrument_id IS NOT DISTINCT FROM provisional
          AND p.fiscal_year=yr AND p.fiscal_period=fp AND p.period_end<>ends AND s.source_id=src AND s.currency_id=cur
    ) THEN
        RAISE EXCEPTION 'Conflicting period ends for the same report. Review V14 check 03.' USING ERRCODE='P0001';
    END IF;
    SELECT id INTO period_key FROM report_period WHERE organization_id IS NOT DISTINCT FROM owner_key
        AND unassigned_instrument_id IS NOT DISTINCT FROM provisional AND fiscal_year=yr AND fiscal_period=fp
        AND period_end=ends;
    IF period_key IS NULL THEN
        INSERT INTO report_period(organization_id,unassigned_instrument_id,fiscal_year,fiscal_period,period_end)
        VALUES(owner_key,provisional,yr,fp,ends) RETURNING id INTO period_key;
    END IF;

    IF starts IS NOT NULL THEN
        IF EXISTS (SELECT FROM report_period WHERE id=period_key AND period_start<>starts) THEN
            RAISE EXCEPTION 'Conflicting period starts' USING ERRCODE='P0001';
        END IF;
        UPDATE report_period SET period_start=starts WHERE id=period_key AND period_start IS NULL;
    END IF;

    FOREACH component IN ARRAY ARRAY['company','share'] LOOP
        target:=CASE WHEN component='share' THEN asset END;
        IF component='company' THEN
            values_in:=to_jsonb(jsonb_populate_record(NULL::company_figures,payload));
        ELSE
            values_in:=to_jsonb(jsonb_populate_record(NULL::share_figures,payload));
        END IF;
        values_in:=jsonb_strip_nulls(values_in-'revision_id');
        IF values_in='{}'::jsonb AND NOT (component='company' AND company IS NOT NULL AND mode_name IN ('LEGACY','ZIP'))
            AND NOT (mode_name='MANUAL' AND provider_source<>'MANUAL' AND coalesce(expected,0)>0
                AND coalesce(payload->>'reset','')=component) THEN
            CONTINUE;
        END IF;
        has_metrics:=true;
        IF component='share' AND asset IS NULL THEN
            RAISE EXCEPTION 'Company row contains share figures' USING ERRCODE='23514';
        END IF;
        INSERT INTO report_series(period_id,source_id,currency_id,instrument_id)
        VALUES(period_key,src,cur,target)
        ON CONFLICT(period_id,source_id,currency_id,instrument_id) DO NOTHING;
        SELECT id INTO STRICT series_key FROM report_series WHERE period_id=period_key
            AND source_id=src AND currency_id=cur AND instrument_id IS NOT DISTINCT FROM target;
        SELECT * INTO base_revision FROM report_history WHERE series_id=series_key AND origin<>'CORRECTION'
            ORDER BY revision_no DESC LIMIT 1;
        IF mode_name='ZIP' AND EXISTS (SELECT FROM current_report WHERE series_id=series_key) THEN
            CONTINUE;
        END IF;
        IF mode_name='LEGACY' AND base_revision.id IS NOT NULL AND base_revision.metrics<>values_in THEN
            RAISE EXCEPTION 'Conflicting company figures during migration' USING ERRCODE='P0001';
        END IF;
        IF expected IS NOT NULL AND expected<>coalesce(
                (SELECT revision_id FROM current_report WHERE series_id=series_key),0) THEN
            RAISE EXCEPTION 'The report has changed' USING ERRCODE='P0001';
        END IF;

        issue_date:=published;
        layer:=mode_name;
        prior_revision:=base_revision;
        IF mode_name='PROVIDER' THEN
            values_in:=coalesce(base_revision.metrics,'{}'::jsonb) || values_in;
            issue_date:=coalesce(published,base_revision.published_on);
        ELSIF mode_name='MANUAL' AND provider_source<>'MANUAL' THEN
            layer:='CORRECTION';
            -- Store only values that differ from the latest original. Clearing a
            -- field reverts it to the provider value or the calculated fallback.
            SELECT coalesce(jsonb_object_agg(k,v),'{}'::jsonb) INTO values_in
                FROM jsonb_each(values_in) AS fields(k,v) WHERE v IS DISTINCT FROM base_revision.metrics->k;
            IF published IS NOT DISTINCT FROM base_revision.published_on THEN issue_date:=NULL; END IF;
            SELECT * INTO prior_revision FROM report_history WHERE series_id=series_key AND origin='CORRECTION'
                ORDER BY revision_no DESC LIMIT 1;
            IF prior_revision.id IS NULL AND values_in='{}'::jsonb AND issue_date IS NULL THEN CONTINUE; END IF;
        END IF;
        IF prior_revision.metrics=values_in AND prior_revision.published_on IS NOT DISTINCT FROM issue_date
            AND (layer<>'PROVIDER' OR prior_revision.document_refs IS NOT DISTINCT FROM documents) THEN CONTINUE; END IF;
        SELECT coalesce(max(revision_no),0)+1 INTO seq FROM report_revision WHERE series_id=series_key;
        INSERT INTO report_revision(series_id,revision_no,origin,published_on,recorded_by,document_refs,recorded_at)
        VALUES(series_key,seq,layer,issue_date,actor,documents,coalesce(captured,clock_timestamp())) RETURNING id INTO rev;
        values_in:=values_in || jsonb_build_object('revision_id',rev);
        IF component='company' THEN
            INSERT INTO company_figures SELECT * FROM jsonb_populate_record(NULL::company_figures,values_in);
        ELSE
            INSERT INTO share_figures SELECT * FROM jsonb_populate_record(NULL::share_figures,values_in);
        END IF;
        written:=true;
    END LOOP;
    IF NOT has_metrics THEN
        RAISE EXCEPTION 'Missing metrics' USING ERRCODE='23514';
    END IF;
    RETURN written;
END $$;
