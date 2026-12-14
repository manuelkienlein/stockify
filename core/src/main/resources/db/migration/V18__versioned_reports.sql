LOCK TABLE instrument,financial_report IN ACCESS EXCLUSIVE MODE;
DROP TRIGGER adopt_legacy_reports ON instrument;
DROP FUNCTION adopt_company_reports();
ALTER VIEW reported_fundamentals RENAME TO reported_fundamentals_v14;
-- Keep an immutable baseline for reconciliation. The application never reads this archive.
ALTER TABLE financial_report RENAME TO financial_report_v14;
DROP TRIGGER validate_currency ON financial_report_v14;

CREATE TABLE report_period (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id bigint REFERENCES organization,
    unassigned_instrument_id varchar(96) REFERENCES instrument,
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period varchar(2) NOT NULL CHECK (fiscal_period IN ('FY','Q1','Q2','Q3','Q4')),
    period_end date NOT NULL,
    period_start date CHECK (period_start<=period_end),
    archived_at timestamptz,
    CHECK (num_nonnulls(organization_id,unassigned_instrument_id)=1),
    UNIQUE NULLS NOT DISTINCT (organization_id,unassigned_instrument_id,fiscal_year,fiscal_period,period_end)
);
CREATE INDEX report_period_unassigned ON report_period(unassigned_instrument_id)
    WHERE unassigned_instrument_id IS NOT NULL;

-- A company series is shared. Each class gets its own series for the same period.
-- The series carries the class key once for all of its revisions.
CREATE TABLE report_series (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    period_id bigint NOT NULL REFERENCES report_period,
    source_id bigint NOT NULL REFERENCES data_source,
    currency_id bigint NOT NULL REFERENCES currency,
    instrument_id varchar(96) REFERENCES instrument,
    UNIQUE NULLS NOT DISTINCT (period_id,source_id,currency_id,instrument_id)
);
CREATE INDEX report_series_instrument ON report_series(instrument_id) WHERE instrument_id IS NOT NULL;
CREATE TABLE report_revision (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    series_id bigint NOT NULL REFERENCES report_series,
    revision_no integer NOT NULL CHECK (revision_no>0),
    origin varchar(16) NOT NULL CHECK (origin IN ('LEGACY','ZIP','PROVIDER','MANUAL','CORRECTION')),
    published_on date,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    recorded_by uuid REFERENCES "user",
    document_refs text,
    UNIQUE (series_id,revision_no)
);
CREATE INDEX report_base_latest ON report_revision(series_id,revision_no DESC) WHERE origin<>'CORRECTION';
CREATE INDEX report_correction_latest ON report_revision(series_id,revision_no DESC) WHERE origin='CORRECTION';
CREATE TABLE company_figures (
    revision_id bigint PRIMARY KEY REFERENCES report_revision,
    revenue numeric(38,18) CHECK (revenue>=0),
    operating_income numeric(38,18),
    net_income numeric(38,18),
    total_assets numeric(38,18) CHECK (total_assets>=0),
    free_cash_flow numeric(38,18)
);
CREATE TABLE share_figures (
    revision_id bigint PRIMARY KEY REFERENCES report_revision,
    eps numeric(38,18),
    pe numeric(38,18) CHECK (pe>0),
    book_value_per_share numeric(38,18),
    dividend_per_share numeric(38,18) CHECK (dividend_per_share>=0),
    revenue_growth numeric(38,18),
    operating_margin numeric(38,18),
    net_margin numeric(38,18),
    free_cash_flow_margin numeric(38,18),
    price_book numeric(38,18) CHECK (price_book>0),
    dividend_yield numeric(38,18) CHECK (dividend_yield>=0)
);

CREATE FUNCTION validate_report_series() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.instrument_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM report_period p JOIN instrument i ON i.id=NEW.instrument_id
        WHERE p.id=NEW.period_id AND (p.unassigned_instrument_id=i.id
            OR (i.kind='STOCK' AND p.organization_id=i.issuer_id))
    ) THEN
        RAISE EXCEPTION 'Class and report owner disagree' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER series_owner BEFORE INSERT OR UPDATE ON report_series
    FOR EACH ROW EXECUTE FUNCTION validate_report_series();

CREATE FUNCTION check_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT FROM report_series s JOIN report_period p ON p.id=s.period_id
               WHERE s.id=NEW.series_id AND p.period_end>NEW.published_on) THEN
        RAISE EXCEPTION 'Publication precedes period end' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER revision_publication BEFORE INSERT ON report_revision
    FOR EACH ROW EXECUTE FUNCTION check_publication();

CREATE FUNCTION validate_report_figure() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    is_company boolean;
    period_code varchar;
BEGIN
    SELECT s.instrument_id IS NULL,p.fiscal_period INTO is_company,period_code
    FROM report_revision r JOIN report_series s ON s.id=r.series_id
    JOIN report_period p ON p.id=s.period_id WHERE r.id=NEW.revision_id;
    IF is_company<>(TG_TABLE_NAME='company_figures') THEN
        RAISE EXCEPTION 'Metrics do not belong to this series' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='share_figures' THEN
        IF NEW.dividend_yield IS NOT NULL AND period_code<>'FY' THEN
            RAISE EXCEPTION 'Dividend yield requires FY' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_figures BEFORE INSERT ON company_figures FOR EACH ROW EXECUTE FUNCTION validate_report_figure();
CREATE TRIGGER check_figures BEFORE INSERT ON share_figures FOR EACH ROW EXECUTE FUNCTION validate_report_figure();

-- Sparse manual corrections survive refreshes. JSON is used only to merge known
-- column names. Stored values are typed NUMERIC columns with constraints.
CREATE VIEW report_history AS
SELECT r.*,jsonb_strip_nulls((CASE WHEN c.revision_id IS NOT NULL THEN to_jsonb(c) ELSE to_jsonb(a) END)-'revision_id') AS metrics
FROM report_revision r
LEFT JOIN company_figures c ON c.revision_id=r.id
LEFT JOIN share_figures a ON a.revision_id=r.id;

-- Optional UTC cutoff for point-in-time queries. A late filing or later correction
-- must not alter what was observable at the requested time.
CREATE FUNCTION report_values_at(known_at timestamptz)
RETURNS TABLE(series_id bigint,instrument_id varchar,period_id bigint,source_id bigint,currency_id bigint,
              published_on date,metrics jsonb,revision_id bigint,corrected boolean)
LANGUAGE sql STABLE AS $$
SELECT s.id AS series_id,s.instrument_id,s.period_id,s.source_id,s.currency_id,
       coalesce(edit.published_on,base.published_on) AS published_on,
       coalesce(base.metrics,'{}'::jsonb) || coalesce(edit.metrics,'{}'::jsonb) AS metrics,
       greatest(base.id,edit.id) AS revision_id,
       coalesce(edit.metrics<>'{}'::jsonb OR edit.published_on IS NOT NULL,false) AS corrected
FROM report_series s
LEFT JOIN LATERAL (
    SELECT * FROM report_history r WHERE r.series_id=s.id AND r.origin<>'CORRECTION'
      AND (known_at IS NULL OR (r.recorded_at<=known_at AND
           (r.published_on IS NULL OR r.published_on<=(known_at AT TIME ZONE 'UTC')::date)))
    ORDER BY r.revision_no DESC LIMIT 1
) base ON true
LEFT JOIN LATERAL (
    SELECT * FROM report_history r WHERE r.series_id=s.id AND r.origin='CORRECTION'
      AND (known_at IS NULL OR (r.recorded_at<=known_at AND
           (r.published_on IS NULL OR r.published_on<=(known_at AT TIME ZONE 'UTC')::date)))
    ORDER BY r.revision_no DESC LIMIT 1
) edit ON true
WHERE base.id IS NOT NULL OR edit.metrics<>'{}'::jsonb
$$;
CREATE VIEW current_report AS SELECT * FROM report_values_at(NULL);

-- One writer for migration, interchange, API edits and unattended imports.
-- Serialize on the owner before checking period dates, then append each changed component.
CREATE FUNCTION record_report(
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
    IF mode_name='PROVIDER' AND provider_source LIKE 'SEC.%' AND EXISTS (
        SELECT FROM organization_profile WHERE id=owner_key
          AND (pending_sec_cik IS NOT NULL OR sec_cik<>substr(provider_source,5))
    ) THEN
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

-- Build one effective observation per instrument. Period identity, not just
-- fiscal year, is part of every join. Company-only reports reach all classes.
CREATE VIEW instrument_report AS
WITH components AS (
    SELECT i.id AS instrument_id, p.id AS period_id, p.organization_id,
           p.fiscal_year,p.fiscal_period,p.period_end,r.source_id,r.currency_id,
           r.instrument_id IS NULL AS shared,r.metrics,r.published_on,r.revision_id,r.corrected
    FROM report_period p JOIN current_report r ON r.period_id=p.id
    JOIN instrument i ON (i.id=p.unassigned_instrument_id OR (i.issuer_id=p.organization_id AND i.kind='STOCK'))
        AND (r.instrument_id IS NULL OR r.instrument_id=i.id)
    WHERE p.archived_at IS NULL
), combined AS (
    SELECT instrument_id,period_id,organization_id,fiscal_year,fiscal_period,period_end,source_id,currency_id,
        max(revision_id) FILTER (WHERE shared) AS company_revision,
        max(revision_id) FILTER (WHERE NOT shared) AS share_revision,
        bool_or(corrected) AS corrected,
        max(published_on) FILTER (WHERE shared) AS company_published_on,
        max(published_on) FILTER (WHERE NOT shared) AS share_published_on,
        coalesce(max(published_on) FILTER (WHERE shared),max(published_on)) AS published_on,
        (array_agg(metrics) FILTER (WHERE shared))[1] AS company_data,
        (array_agg(metrics) FILTER (WHERE NOT shared))[1] AS share_data
    FROM components GROUP BY instrument_id,period_id,organization_id,fiscal_year,fiscal_period,period_end,source_id,currency_id
)
SELECT b.*,s.source,c.code AS currency,coalesce(company_data,'{}'::jsonb)||coalesce(share_data,'{}'::jsonb) AS data
FROM combined b JOIN source_catalog s ON s.id=b.source_id JOIN currency c ON c.id=b.currency_id;

CREATE VIEW reported_fundamentals AS
SELECT b.instrument_id,b.fiscal_year,b.fiscal_period,b.source,b.currency,b.period_end,
       c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow,
       a.eps,a.pe,b.published_on,a.book_value_per_share,a.dividend_per_share,
       a.revenue_growth,a.operating_margin,a.net_margin,a.free_cash_flow_margin,a.price_book,a.dividend_yield,
       b.company_revision,b.share_revision,b.corrected,b.company_published_on,b.share_published_on
FROM instrument_report b
CROSS JOIN LATERAL jsonb_populate_record(NULL::company_figures,b.data) c
CROSS JOIN LATERAL jsonb_populate_record(NULL::share_figures,b.data) a;

-- Export the effective snapshot, preserving the v1 separation of owners.
CREATE VIEW financial_report AS
WITH observations AS (
    SELECT r.instrument_id,CASE WHEN r.instrument_id IS NULL THEN p.organization_id END AS organization_id,
           p.fiscal_year,p.fiscal_period,p.period_end,r.published_on,s.source,r.currency_id,r.metrics
    FROM current_report r JOIN report_period p ON p.id=r.period_id JOIN source_catalog s ON s.id=r.source_id
    WHERE p.organization_id IS NOT NULL
    UNION ALL
    SELECT i.instrument_id,NULL::bigint,i.fiscal_year,i.fiscal_period,i.period_end,i.published_on,i.source,i.currency_id,i.data
    FROM instrument_report i WHERE i.organization_id IS NULL
)
SELECT o.instrument_id,o.organization_id,o.fiscal_year,o.fiscal_period,o.period_end,o.published_on,o.source,o.currency_id,
       c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow,
       a.eps,a.pe,a.book_value_per_share,a.dividend_per_share,
       a.revenue_growth,a.operating_margin,a.net_margin,a.free_cash_flow_margin,a.price_book,a.dividend_yield
FROM observations o
CROSS JOIN LATERAL jsonb_populate_record(NULL::company_figures,o.metrics) c
CROSS JOIN LATERAL jsonb_populate_record(NULL::share_figures,o.metrics) a;

DO $$
DECLARE old_row financial_report_v14%ROWTYPE;
BEGIN
    FOR old_row IN SELECT * FROM financial_report_v14 ORDER BY organization_id NULLS LAST,id LOOP
        PERFORM record_report(old_row.instrument_id,old_row.organization_id,old_row.fiscal_year::integer,
            old_row.fiscal_period,old_row.period_end,old_row.published_on,old_row.source,
            currency_code(old_row.currency_id),to_jsonb(old_row),'LEGACY');
    END LOOP;
    IF EXISTS (
        (SELECT to_jsonb(o)-'id'-'created_at' FROM financial_report_v14 o
         EXCEPT ALL SELECT to_jsonb(n) FROM financial_report n)
        UNION ALL
        (SELECT to_jsonb(n) FROM financial_report n
         EXCEPT ALL SELECT to_jsonb(o)-'id'-'created_at' FROM financial_report_v14 o)
    ) THEN
        RAISE EXCEPTION 'V14 and normalized report snapshots differ. Review legacy owners before retrying.';
    END IF;
    -- The archive check above includes issuers with no active share class.
    -- Also verify the actual instrument-level reads, including shared values.
    IF EXISTS (
        WITH incoming AS (SELECT to_jsonb(o) AS data FROM reported_fundamentals_v14 o),
        outgoing AS (SELECT to_jsonb(n)-ARRAY['company_revision','share_revision','corrected',
                         'company_published_on','share_published_on'] AS data FROM reported_fundamentals n)
        (TABLE incoming EXCEPT ALL TABLE outgoing)
        UNION ALL (TABLE outgoing EXCEPT ALL TABLE incoming)
    ) THEN
        RAISE EXCEPTION 'Instrument reports changed during V18 migration. Check period and issuer mappings.';
    END IF;
END $$;

CREATE FUNCTION protect_report_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Append a new report revision instead of altering history' USING ERRCODE='23514';
END $$;
CREATE TRIGGER immutable_legacy BEFORE INSERT OR UPDATE OR DELETE ON financial_report_v14
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();
CREATE TRIGGER immutable_revision BEFORE UPDATE OR DELETE ON report_revision
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();
CREATE TRIGGER immutable_company BEFORE UPDATE OR DELETE ON company_figures
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();
CREATE TRIGGER immutable_share BEFORE UPDATE OR DELETE ON share_figures
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();

-- Preserve a provisional company's identical history when an issuer already
-- has the same series. Detached series are archived, never mixed into live data.

CREATE FUNCTION assign_report_owner() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    provisional report_period%ROWTYPE;
    dest bigint;
BEGIN
    IF OLD.kind='STOCK' AND NEW.kind<>'STOCK' AND EXISTS (
        SELECT FROM report_period WHERE unassigned_instrument_id=NEW.id AND archived_at IS NULL
    ) THEN
        RAISE EXCEPTION 'Historical reports require an explicit reclassification' USING ERRCODE='P0001';
    END IF;
    IF OLD.kind='STOCK' AND OLD.issuer_id IS NOT NULL AND
       (NEW.kind<>'STOCK' OR OLD.issuer_id IS DISTINCT FROM NEW.issuer_id)
       AND EXISTS (SELECT FROM report_period WHERE organization_id=OLD.issuer_id) THEN
        RAISE EXCEPTION 'Historical reports require an explicit issuer migration' USING ERRCODE='P0001';
    END IF;
    IF NEW.kind<>'STOCK' OR NEW.issuer_id IS NULL THEN RETURN NEW; END IF;
    PERFORM 1 FROM organization WHERE id=NEW.issuer_id FOR UPDATE;
    FOR provisional IN SELECT * FROM report_period WHERE unassigned_instrument_id=NEW.id AND archived_at IS NULL LOOP
        IF EXISTS (
            SELECT FROM current_report a JOIN current_report b USING(source_id,currency_id)
            JOIN report_period t ON t.id=b.period_id AND t.organization_id=NEW.issuer_id
            WHERE a.period_id=provisional.id AND t.fiscal_year=provisional.fiscal_year AND t.fiscal_period=provisional.fiscal_period
              AND (t.period_end<>provisional.period_end OR
                   (a.instrument_id IS NULL AND b.instrument_id IS NULL AND
                   (a.metrics<>b.metrics OR a.published_on IS DISTINCT FROM b.published_on)))
        ) THEN
            RAISE EXCEPTION 'Conflicting company reports' USING ERRCODE='P0001';
        END IF;
        SELECT id INTO dest FROM report_period WHERE organization_id=NEW.issuer_id
            AND fiscal_year=provisional.fiscal_year AND fiscal_period=provisional.fiscal_period AND period_end=provisional.period_end;
        IF dest IS NULL THEN
            UPDATE report_period SET organization_id=NEW.issuer_id,unassigned_instrument_id=NULL WHERE id=provisional.id;
        ELSE
            IF EXISTS (SELECT FROM report_period WHERE id=dest AND period_start<>provisional.period_start) THEN
                RAISE EXCEPTION 'Conflicting period starts' USING ERRCODE='P0001';
            END IF;
            UPDATE report_period SET period_start=provisional.period_start WHERE id=dest AND period_start IS NULL;
            UPDATE report_series s SET period_id=dest WHERE period_id=provisional.id AND NOT EXISTS (
                SELECT FROM report_series other WHERE other.period_id=dest AND other.source_id=s.source_id
                  AND other.currency_id=s.currency_id AND other.instrument_id IS NOT DISTINCT FROM s.instrument_id);
            UPDATE report_period SET archived_at=clock_timestamp() WHERE id=provisional.id;
        END IF;
    END LOOP;
    RETURN NEW;
END $$;
CREATE TRIGGER assign_reports AFTER UPDATE OF issuer_id,kind ON instrument FOR EACH ROW
    WHEN (OLD.issuer_id IS DISTINCT FROM NEW.issuer_id OR OLD.kind<>NEW.kind)
    EXECUTE FUNCTION assign_report_owner();
