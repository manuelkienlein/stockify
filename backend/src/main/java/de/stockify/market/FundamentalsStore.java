package de.stockify.market;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static de.stockify.market.MarketModels.FiscalPeriod;
import static de.stockify.market.MarketModels.Fundamentals;
import static de.stockify.market.MarketModels.FundamentalsBatchInput;
import static de.stockify.market.MarketModels.FundamentalsBatchResult;
import static de.stockify.market.MarketModels.FundamentalsInput;
import static de.stockify.market.MarketModels.Page;
import static de.stockify.market.MarketStore.decimalText;
import static de.stockify.market.MarketStore.requireInstrument;

@ApplicationScoped
public class FundamentalsStore {
    private final DataSource dataSource;

    @Inject
    public FundamentalsStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Page<Fundamentals> list(String id, LocalDate from, LocalDate to, String source, String currency, int offset, int limit) {
        String sql = """
                WITH filtered AS (
                    SELECT instrument_id, fiscal_year, fiscal_period, period_end, source, currency,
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
                    LEFT JOIN instrument_sync s ON s.instrument_id=p.instrument_id
                    WHERE p.instrument_id=filtered_page.instrument_id AND p.currency=filtered_page.currency
                      AND filtered_page.period_end<=current_date
                      AND p.quote_date BETWEEN filtered_page.period_end - 7 AND filtered_page.period_end
                    ORDER BY p.quote_date DESC,(p.source='MANUAL') DESC,(p.feed_id=s.feed_id) DESC NULLS LAST,p.feed_id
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
                return MarketStore.page(result, "instrument_id", FundamentalsStore::map, offset, limit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Fundamentals read failed.", exception);
        }
    }

    @Transactional
    public FundamentalsBatchResult upsert(String id, FundamentalsBatchInput batch) {
        return savePeriods(id, batch, SaveMode.UPSERT);
    }

    @Transactional
    public FundamentalsBatchResult replace(String id, FundamentalsBatchInput batch) {
        return savePeriods(id, batch, SaveMode.REPLACE);
    }

    @Transactional
    public FundamentalsBatchResult importPeriods(String id, FundamentalsBatchInput batch) {
        return savePeriods(id, batch, SaveMode.IMPORT);
    }

    private enum SaveMode { UPSERT, REPLACE, IMPORT }

    private FundamentalsBatchResult savePeriods(String id, FundamentalsBatchInput batch, SaveMode mode) {
        boolean replaceReport = mode == SaveMode.REPLACE;
        boolean importReport = mode == SaveMode.IMPORT;
        if (batch == null || batch.periods() == null || batch.periods().isEmpty() || batch.periods().size() > 1000) {
            throw ApiProblem.badRequest("A fundamentals batch must contain between 1 and 1000 periods.");
        }
        String source = MarketValidation.source(batch.source());
        List<FundamentalsInput> periods = validatePeriods(batch.periods());
        String sql = """
                INSERT INTO financial_report (instrument_id, fiscal_year, fiscal_period, period_end, source, currency,
                                                     revenue, operating_income, net_income, eps, pe, total_assets, free_cash_flow, published_on, book_value_per_share, dividend_per_share,
                                                     revenue_growth, operating_margin, net_margin, free_cash_flow_margin, price_book, dividend_yield)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (instrument_id, fiscal_year, fiscal_period, source, currency) DO UPDATE
                SET period_end = EXCLUDED.period_end, published_on = %s, %s
                """.formatted(updatedPublication("financial_report", importReport),
                updatedMetrics("financial_report", importReport, "revenue", "operating_income", "net_income",
                "eps", "total_assets", "free_cash_flow", "book_value_per_share", "dividend_per_share"));
        if (!importReport) {
            sql += """
                    , pe=EXCLUDED.pe, revenue_growth=EXCLUDED.revenue_growth, operating_margin=EXCLUDED.operating_margin,
                    net_margin=EXCLUDED.net_margin, free_cash_flow_margin=EXCLUDED.free_cash_flow_margin,
                    price_book=EXCLUDED.price_book, dividend_yield=EXCLUDED.dividend_yield
                    """;
        }
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requireInstrument(connection, id);
            Long issuer;
            try (var lock=CatalogStore.query(connection,"SELECT CASE WHEN kind='STOCK' THEN issuer_id END FROM instrument WHERE id=? FOR UPDATE",id);
                 var row=lock.executeQuery()) { row.next(); issuer=row.getObject(1,Long.class); }
            for (FundamentalsInput period : periods) {
                if (issuer!=null) {
                    boolean hasCompanyFigures = period.revenue()!=null || period.operatingIncome()!=null || period.netIncome()!=null
                        || period.totalAssets()!=null || period.freeCashFlow()!=null;
                    if (hasCompanyFigures) CatalogStore.update(connection,"""
                        INSERT INTO financial_report (organization_id,fiscal_year,fiscal_period,period_end,published_on,source,currency,
                            revenue,operating_income,net_income,total_assets,free_cash_flow) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                        ON CONFLICT(organization_id,fiscal_year,fiscal_period,source,currency) DO UPDATE SET
                            period_end=excluded.period_end,published_on=%s,
                            %s
                        """.formatted(updatedPublication("financial_report", !replaceReport),
                            updatedMetrics("financial_report", importReport, "revenue", "operating_income", "net_income",
                            "total_assets", "free_cash_flow")),issuer,period.fiscalYear(),period.fiscalPeriod().name(),period.periodEnd(),period.publishedOn(),
                        source,period.currency(),period.revenue(),period.operatingIncome(),period.netIncome(),period.totalAssets(),period.freeCashFlow());
                    else if (replaceReport) CatalogStore.update(connection,"""
                        DELETE FROM financial_report WHERE organization_id=? AND fiscal_year=? AND fiscal_period=? AND source=? AND currency=?
                        """,issuer,period.fiscalYear(),period.fiscalPeriod().name(),source,period.currency());
                    if (period.eps()==null && period.pe()==null && period.bookValuePerShare()==null && period.dividendPerShare()==null
                            && !hasReportedRatios(period)) {
                        if (importReport) continue;
                        CatalogStore.update(connection,"DELETE FROM financial_report WHERE instrument_id=? AND fiscal_year=? AND fiscal_period=? AND source=? AND currency=?",
                            id,period.fiscalYear(),period.fiscalPeriod().name(),source,period.currency());
                        continue;
                    }
                }

                statement.setString(1, id);
                statement.setInt(2, period.fiscalYear());
                statement.setString(3, period.fiscalPeriod().name());
                statement.setObject(4, period.periodEnd());
                statement.setString(5, source);
                statement.setString(6, period.currency());
                statement.setBigDecimal(7, issuer==null ? period.revenue() : null);
                statement.setBigDecimal(8, issuer==null ? period.operatingIncome() : null);
                statement.setBigDecimal(9, issuer==null ? period.netIncome() : null);
                statement.setBigDecimal(10, period.eps());
                statement.setBigDecimal(11, period.pe());
                statement.setBigDecimal(12, issuer==null ? period.totalAssets() : null);
                statement.setBigDecimal(13, issuer==null ? period.freeCashFlow() : null);
                statement.setObject(14,period.publishedOn());
                statement.setBigDecimal(15,period.bookValuePerShare());
                statement.setBigDecimal(16,period.dividendPerShare());
                statement.setBigDecimal(17, period.revenueGrowth());
                statement.setBigDecimal(18, period.operatingMargin());
                statement.setBigDecimal(19, period.netMargin());
                statement.setBigDecimal(20, period.freeCashFlowMargin());
                statement.setBigDecimal(21, period.priceBook());
                statement.setBigDecimal(22, period.dividendYield());
                statement.addBatch();
            }
            statement.executeBatch();
            if (importReport) CatalogStore.update(connection,"""
                    INSERT INTO financial_report_import(instrument_id,source,last_imported_at) VALUES (?,?,now())
                    ON CONFLICT(instrument_id,source) DO UPDATE SET last_imported_at=excluded.last_imported_at
                    """,id,source);
            return new FundamentalsBatchResult(periods.size());
        } catch (SQLException exception) {
            throw new IllegalStateException("Fundamentals update failed.", exception);
        }
    }

    private static String updatedMetrics(String table, boolean keepMissing, String... columns) {
        return Arrays.stream(columns).map(column -> {
            String incoming = "EXCLUDED." + column;
            return column + " = " + (keepMissing ? "coalesce(" + incoming + ", " + table + "." + column + ")" : incoming);
        }).collect(Collectors.joining(", "));
    }

    private static String updatedPublication(String table, boolean keepMissing) {
        String oldDate = table + ".published_on";
        return keepMissing ? "coalesce(EXCLUDED.published_on, CASE WHEN " + oldDate + " >= EXCLUDED.period_end THEN " + oldDate + " END)"
                : "EXCLUDED.published_on";
    }

    private static List<FundamentalsInput> validatePeriods(List<FundamentalsInput> periods) {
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
            validateValues(period);
            accepted.add(new FundamentalsInput(period.periodEnd(), period.fiscalYear(), period.fiscalPeriod(), currency,
                    period.revenue(), period.operatingIncome(), period.netIncome(), period.eps(), period.pe(), period.totalAssets(), period.freeCashFlow(), period.publishedOn(),
                    period.bookValuePerShare(), period.dividendPerShare(), period.revenueGrowth(), period.operatingMargin(),
                    period.netMargin(), period.freeCashFlowMargin(), period.priceBook(), period.dividendYield()));
        }
        accepted.sort(Comparator.comparingInt(FundamentalsInput::fiscalYear)
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency));
        return accepted;
    }

    private static boolean hasReportedRatios(FundamentalsInput period) {
        return period.revenueGrowth()!=null || period.operatingMargin()!=null || period.netMargin()!=null
                || period.freeCashFlowMargin()!=null || period.priceBook()!=null || period.dividendYield()!=null;
    }

    private static void validateValues(FundamentalsInput period) {
        if (period.revenue() == null && period.operatingIncome() == null && period.netIncome() == null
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
                decimalText(result.getBigDecimal("dividend_yield"))
        );
    }

    private record PeriodKey(int year, FiscalPeriod period, String currency) {
    }
}
