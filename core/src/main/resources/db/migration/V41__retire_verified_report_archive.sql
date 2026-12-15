-- Compare the immutable baseline to its original revisions, including
-- superseded figures and issuers with no active share class. V18 may have
-- split a single input into separate company and per-share payloads.
LOCK TABLE financial_report IN ACCESS EXCLUSIVE MODE;
DO $$
DECLARE missing_id bigint;
BEGIN
    WITH expected AS (
        SELECT a.*,part.company,part.metrics
        FROM financial_report a
        CROSS JOIN LATERAL (VALUES
            (true,jsonb_strip_nulls(to_jsonb(jsonb_populate_record(NULL::company_figures,to_jsonb(a)))-'revision_id')),
            (false,jsonb_strip_nulls(to_jsonb(jsonb_populate_record(NULL::share_figures,to_jsonb(a)))-'revision_id'))
        ) part(company,metrics)
        WHERE part.metrics<>'{}'::jsonb OR (part.company AND a.organization_id IS NOT NULL)
    )
    SELECT e.id INTO missing_id FROM expected e WHERE NOT EXISTS (
        SELECT FROM report_history h JOIN report_series s ON s.id=h.series_id
        JOIN report_period p ON p.id=s.period_id JOIN source_catalog src ON src.id=s.source_id
        WHERE h.origin='LEGACY' AND h.metrics=e.metrics AND h.published_on IS NOT DISTINCT FROM e.published_on
          AND (p.fiscal_year,p.fiscal_period,p.period_end,src.source,s.currency_id)
              =(e.fiscal_year,e.fiscal_period,e.period_end,e.source,e.currency_id)
          AND CASE WHEN NOT e.company THEN s.instrument_id=e.instrument_id
                   WHEN e.organization_id IS NOT NULL THEN s.instrument_id IS NULL AND p.organization_id=e.organization_id
                   ELSE s.instrument_id IS NULL AND (p.unassigned_instrument_id=e.instrument_id OR EXISTS (
                       SELECT FROM report_series share WHERE share.period_id=p.id AND share.instrument_id=e.instrument_id
                   )) END
    ) LIMIT 1;
    IF missing_id IS NOT NULL THEN
        RAISE EXCEPTION 'No matching historical revision for financial_report id %. Archive retained.',missing_id;
    END IF;
END $$;
DROP VIEW reported_fundamentals_archive;
DROP TABLE financial_report;
