-- Free the table name first. Both views keep their existing dependencies.
ALTER VIEW financial_report RENAME TO financial_report_export;
ALTER TABLE financial_report_v14 RENAME TO financial_report;
ALTER VIEW reported_fundamentals_v14 RENAME TO reported_fundamentals_archive;

COMMENT ON TABLE financial_report IS
    'Read-only snapshot before report versioning. Use financial_report_export for current figures.';
COMMENT ON VIEW financial_report_export IS
    'Current financial reports including effective corrections, grouped by owner for export.';
COMMENT ON VIEW reported_fundamentals_archive IS
    'Archived financial reports mapped to instruments using current issuer assignments.';
