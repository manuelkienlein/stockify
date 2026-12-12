package de.stockify.fundamentals;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.stockify.marketdata.MarketJdbc;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketJdbc.decimalText;
import static de.stockify.marketdata.MarketJdbc.requireInstrument;
import static de.stockify.marketdata.MarketModels.FiscalPeriod;
import static de.stockify.marketdata.MarketModels.Fundamentals;
import static de.stockify.marketdata.MarketModels.FundamentalsBatchInput;
import static de.stockify.marketdata.MarketModels.FundamentalsBatchResult;
import static de.stockify.marketdata.MarketModels.FundamentalsInput;
import static de.stockify.marketdata.MarketModels.Page;
import static de.stockify.marketdata.MarketModels.ReportScope;

@ApplicationScoped
public class FundamentalsStore {
    private final DataSource dataSource;
    @Inject com.fasterxml.jackson.databind.ObjectMapper json;

    @Inject
    public FundamentalsStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Page<Fundamentals> list(String id, LocalDate from, LocalDate to, String source, String currency, int offset, int limit) {
        String sql = """
                WITH filtered AS (
                    SELECT instrument_id, fiscal_year, fiscal_period, period_end, source, currency, company_revision, share_revision, corrected, company_published_on, share_published_on,
                           revenue, operating_income, net_income, eps, pe, total_assets, free_cash_flow, published_on, book_value_per_share, dividend_per_share,
                           revenue_growth, operating_margin, net_margin, free_cash_flow_margin, price_book, dividend_yield
                    FROM reported_fundamentals
                    WHERE instrument_id = ? AND period_end BETWEEN coalesce(?, '-infinity'::date) AND coalesce(?, 'infinity'::date)
                      AND source = coalesce(?, source) AND currency = coalesce(?, currency)
                ), filtered_page AS (
                    SELECT * FROM filtered ORDER BY period_end, fiscal_year, fiscal_period, source, currency LIMIT ? OFFSET ?
                )
                SELECT filtered_page.*, totals.total, quote.close_price AS period_end_close,
                       CASE WHEN filtered_page.fiscal_period='FY' AND filtered_page.eps>0
                            THEN quote.close_price / filtered_page.eps END AS year_end_pe
                FROM (SELECT count(*) AS total FROM filtered) totals LEFT JOIN filtered_page ON true
                LEFT JOIN LATERAL (
                    SELECT p.close_price FROM instrument_price p
                    WHERE p.instrument_id=filtered_page.instrument_id AND p.currency=filtered_page.currency
                      AND filtered_page.period_end<=current_date
                      AND p.quote_date BETWEEN filtered_page.period_end - 7 AND filtered_page.period_end
                    ORDER BY p.quote_date DESC,p.priority,p.feed_id
                    LIMIT 1
                ) quote ON true
                ORDER BY filtered_page.period_end, filtered_page.fiscal_year, filtered_page.fiscal_period, filtered_page.source, filtered_page.currency
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requireInstrument(connection, id);
            statement.setString(1, id);
            statement.setObject(2, from, Types.DATE);
            statement.setObject(3, to, Types.DATE);
            statement.setString(4, source);
            statement.setString(5, currency);
            statement.setInt(6, limit);
            statement.setInt(7, offset);
            try (ResultSet result = statement.executeQuery()) {
                return MarketJdbc.page(result, "instrument_id", FundamentalsStore::map, offset, limit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Fundamentals read failed.", exception);
        }
    }

    @Transactional
    public FundamentalsBatchResult save(String id, FundamentalsBatchInput batch, UUID actor) {
        return savePeriods(id, batch, actor, false);
    }

    @Transactional
    public FundamentalsBatchResult importPeriods(String id, FundamentalsBatchInput batch) {
        return savePeriods(id, batch, null, true);
    }

    private FundamentalsBatchResult savePeriods(String id, FundamentalsBatchInput batch, UUID actor, boolean provider) {
        if (batch == null || batch.periods() == null || batch.periods().isEmpty() || batch.periods().size() > 1000)
            throw ApiProblem.badRequest("A fundamentals batch must contain between 1 and 1000 periods.");
        if (batch.expectedRevision()!=null && (batch.expectedRevision()<0 || (batch.expectedRevision()>0 && batch.scope()==null) || batch.periods().size()!=1))
            throw ApiProblem.badRequest("Für die Versionsprüfung genau einen Berichtsteil wählen.");
        String source = MarketValidation.source(batch.source());
        boolean mayReset = !provider && !"MANUAL".equals(source) && batch.scope()!=null
                && batch.expectedRevision()!=null && batch.expectedRevision()>0;
        List<FundamentalsInput> periods = validatePeriods(batch.periods(),mayReset);
        try (Connection db = dataSource.getConnection()) {
            requireInstrument(db, id);
            int changed = 0;
            for (var period : periods) {
                var values = metrics(period,batch.scope(),mayReset);
                if (provider && period.periodStart()!=null) values.put("period_start",period.periodStart().toString());
                try (var stmt = Jdbc.query(db, """
                        SELECT record_report(?,NULL,?,?,?,?::date,?,?,?::jsonb,?,?::uuid,?,NULL,?::bigint)
                        """, id, period.fiscalYear(),period.fiscalPeriod().name(),period.periodEnd(),period.publishedOn(),
                        source,period.currency(),values.toString(),provider ? "PROVIDER" : "MANUAL",actor,
                        provider ? period.documentRefs() : null,batch.expectedRevision());
                     var result = stmt.executeQuery()) {
                    result.next();
                    if (result.getBoolean(1)) changed++;
                }
            }
            if (provider) Jdbc.update(db, """
                    INSERT INTO api_report_sync(instrument_id,source_id,last_imported_at) VALUES (?,resolve_source(?),now())
                    ON CONFLICT(instrument_id,source_id) DO UPDATE SET last_imported_at=excluded.last_imported_at
                    """,id,source);
            return new FundamentalsBatchResult(changed);
        } catch (SQLException ex) {
            if ("P0001".equals(ex.getSQLState()) || "23505".equals(ex.getSQLState()))
                throw ApiProblem.conflict("Berichtsstand oder Periodenende weicht ab. Bitte neu laden und prüfen.");
            if ("23514".equals(ex.getSQLState()))
                throw ApiProblem.badRequest("Währung oder Berichtsdaten sind ungültig.");
            throw new IllegalStateException("Fundamentals update failed.",ex);
        }
    }

    static ObjectNode metrics(FundamentalsInput p, ReportScope scope, boolean mayReset) {
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        if (scope != ReportScope.SHARE) {
            data.put("revenue",p.revenue()).put("operating_income",p.operatingIncome()).put("net_income",p.netIncome())
                    .put("total_assets",p.totalAssets()).put("free_cash_flow",p.freeCashFlow());
        }
        if (scope != ReportScope.COMPANY) {
            data.put("eps",p.eps()).put("pe",p.pe()).put("book_value_per_share",p.bookValuePerShare())
                    .put("dividend_per_share",p.dividendPerShare()).put("revenue_growth",p.revenueGrowth())
                    .put("operating_margin",p.operatingMargin()).put("net_margin",p.netMargin())
                    .put("free_cash_flow_margin",p.freeCashFlowMargin()).put("price_book",p.priceBook())
                    .put("dividend_yield",p.dividendYield());
        }
        if (data.properties().stream().allMatch(e -> e.getValue().isNull())) {
            if (!mayReset || scope==null) throw ApiProblem.badRequest("Der gewählte Berichtsteil enthält keine Kennzahlen.");
            data.put("reset",scope == ReportScope.COMPANY ? "company" : "share");
        }
        return data;
    }

    public record Revision(
            String id,
            String scope,
            int version,
            String origin,
            @Schema(nullable = true) LocalDate publishedOn,
            java.time.Instant recordedAt,
            @Schema(nullable = true) String documents,
            @Schema(nullable = true) LocalDate periodStart, java.util.Map<String,
            String> values) {}

    public List<Revision> history(String id, int year, FiscalPeriod period, String currency, String source) {
        if (year<1900 || year>2100 || period==null) throw ApiProblem.badRequest("Jahr und Periode fehlen.");
        String sql = """
                SELECT h.id,s.instrument_id,h.revision_no,h.origin,h.published_on,h.recorded_at,h.document_refs,p.period_start,
                       (SELECT jsonb_object_agg(k,v) FROM jsonb_each_text(h.metrics) f(k,v)) AS metrics
                FROM instrument i JOIN report_period p ON p.unassigned_instrument_id=i.id
                    OR (i.kind='STOCK' AND p.organization_id=i.issuer_id)
                JOIN report_series s ON s.period_id=p.id AND (s.instrument_id IS NULL OR s.instrument_id=i.id)
                JOIN report_history h ON h.series_id=s.id JOIN source_catalog d ON d.id=s.source_id
                JOIN currency c ON c.id=s.currency_id
                WHERE i.id=? AND p.fiscal_year=? AND p.fiscal_period=? AND c.code=? AND d.source=?
                ORDER BY h.recorded_at DESC,h.id DESC
                """;
        try (var db=dataSource.getConnection(); var stmt=Jdbc.query(db,sql,id,year,period.name(),currency,source);
             var rows=stmt.executeQuery()) {
            var result=new ArrayList<Revision>();
            while (rows.next()) {
                var metrics=new java.util.LinkedHashMap<String,String>();
                String data=rows.getString("metrics");
                if (data!=null) json.readTree(data).properties().forEach(e -> metrics.put(e.getKey(),
                        decimalText(new BigDecimal(e.getValue().asText()))));
                result.add(new Revision(rows.getString("id"),rows.getString("instrument_id")==null ? "COMPANY" : "SHARE",
                        rows.getInt("revision_no"),rows.getString("origin"),rows.getObject("published_on",LocalDate.class),
                        rows.getTimestamp("recorded_at").toInstant(),rows.getString("document_refs"),rows.getObject("period_start",LocalDate.class),metrics));
            }
            return result;
        } catch (SQLException | java.io.IOException ex) {
            throw new IllegalStateException("Report history unavailable.",ex);
        }
    }

    private static List<FundamentalsInput> validatePeriods(List<FundamentalsInput> periods, boolean mayReset) {
        List<FundamentalsInput> accepted = new ArrayList<>();
        Set<PeriodKey> seen = new HashSet<>();
        for (FundamentalsInput period : periods) {
            if (period == null || period.fiscalPeriod() == null || period.fiscalYear() < 1900 || period.fiscalYear() > 2100) {
                throw ApiProblem.badRequest("Fiscal year (1900–2100) and period (FY or Q1–Q4) are required.");
            }
            MarketValidation.calendarDate(period.periodEnd(), "Period end");
            String currency = MarketValidation.currency(period.currency());
            if (!seen.add(new PeriodKey(period.fiscalYear(), period.fiscalPeriod(), currency))) {
                throw ApiProblem.badRequest("A batch cannot repeat a fiscal period for the same currency.");
            }
            if (period.publishedOn()!=null && period.publishedOn().isBefore(period.periodEnd()))
                throw ApiProblem.badRequest("Publication precedes period end.");
            validateValues(period,mayReset);
            accepted.add(new FundamentalsInput(period.periodEnd(), period.fiscalYear(), period.fiscalPeriod(), currency,
                    period.revenue(), period.operatingIncome(), period.netIncome(), period.eps(), period.pe(), period.totalAssets(), period.freeCashFlow(), period.publishedOn(),
                    period.bookValuePerShare(), period.dividendPerShare(), period.revenueGrowth(), period.operatingMargin(),
                    period.netMargin(), period.freeCashFlowMargin(), period.priceBook(), period.dividendYield(), period.documentRefs(), period.periodStart()));
        }
        accepted.sort(Comparator.comparingInt(FundamentalsInput::fiscalYear)
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency));
        return accepted;
    }

    private static boolean hasReportedRatios(FundamentalsInput period) {
        return period.revenueGrowth()!=null || period.operatingMargin()!=null || period.netMargin()!=null
                || period.freeCashFlowMargin()!=null || period.priceBook()!=null || period.dividendYield()!=null;
    }

    private static void validateValues(FundamentalsInput period, boolean mayReset) {
        if (!mayReset && period.revenue() == null && period.operatingIncome() == null && period.netIncome() == null
                && period.eps() == null && period.pe() == null && period.totalAssets() == null && period.freeCashFlow() == null
                && period.bookValuePerShare() == null && period.dividendPerShare() == null && !hasReportedRatios(period)) {
            throw ApiProblem.badRequest("Each period must include at least one fundamental value.");
        }
        metric(period.revenue(), "Revenue", 0);
        metric(period.operatingIncome(), "Operating income", -1);
        metric(period.netIncome(), "Net income", -1);
        metric(period.bookValuePerShare(), "Book value per share", -1);
        metric(period.dividendPerShare(), "Dividend per share", 0);
        metric(period.revenueGrowth(), "Revenue growth", -1);
        metric(period.operatingMargin(), "Operating margin", -1);
        metric(period.netMargin(), "Net margin", -1);
        metric(period.freeCashFlowMargin(), "Free cash flow margin", -1);
        metric(period.priceBook(), "Price/book", 1);
        metric(period.dividendYield(), "Dividend yield", 0);
        if (period.dividendYield() != null && period.fiscalPeriod() != FiscalPeriod.FY) {
            throw ApiProblem.badRequest("Year-end dividend yield requires an annual report.");
        }
        metric(period.eps(), "EPS", -1);
        metric(period.pe(), "P/E", 1);
        metric(period.totalAssets(), "Total assets", 0);
        metric(period.freeCashFlow(), "Free cash flow", -1);
    }

    private static void metric(BigDecimal value, String label, int minimumSign) {
        if (value == null) {
            return;
        }
        if (value.signum() < minimumSign) {
            throw ApiProblem.badRequest(label + (minimumSign == 1 ? " must be positive." : " must be non-negative."));
        }
        MarketValidation.numericPrecision(value, label);
    }

    private static Fundamentals map(ResultSet result) throws SQLException {
        return new Fundamentals(
                result.getString("instrument_id"), result.getObject("period_end", LocalDate.class), result.getInt("fiscal_year"),
                FiscalPeriod.valueOf(result.getString("fiscal_period")), result.getString("source"), result.getString("currency"),
                decimalText(result.getBigDecimal("revenue")), decimalText(result.getBigDecimal("operating_income")),
                decimalText(result.getBigDecimal("net_income")), decimalText(result.getBigDecimal("eps")),
                decimalText(result.getBigDecimal("pe")), decimalText(result.getBigDecimal("total_assets")),
                decimalText(result.getBigDecimal("free_cash_flow")),result.getObject("published_on",LocalDate.class), decimalText(result.getBigDecimal("year_end_pe")),
                decimalText(result.getBigDecimal("book_value_per_share")), decimalText(result.getBigDecimal("dividend_per_share")),
                decimalText(result.getBigDecimal("period_end_close")),
                decimalText(result.getBigDecimal("revenue_growth")),
                decimalText(result.getBigDecimal("operating_margin")),
                decimalText(result.getBigDecimal("net_margin")),
                decimalText(result.getBigDecimal("free_cash_flow_margin")),
                decimalText(result.getBigDecimal("price_book")),
                decimalText(result.getBigDecimal("dividend_yield")), result.getString("company_revision"),
                result.getString("share_revision"),result.getBoolean("corrected"),
                result.getObject("company_published_on",LocalDate.class),result.getObject("share_published_on",LocalDate.class)
        );
    }

    private record PeriodKey(int year, FiscalPeriod period, String currency) {
    }
}
