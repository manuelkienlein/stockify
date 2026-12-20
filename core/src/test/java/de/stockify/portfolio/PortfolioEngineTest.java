package de.stockify.portfolio;

import de.stockify.ledger.LedgerModels.BookingType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.ledger.LedgerModels.BookingType.*;
import static de.stockify.portfolio.PortfolioEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class PortfolioEngineTest {
    private static final Instrument ACME = new Instrument("acme", "ACME", "Acme Corp.", "STOCK");

    @Test
    void dividendQuantitiesFollowBookingOrderAndUseUnitsAtTheTime() {
        var day = LocalDate.of(2026, 1, 6);
        var buy = entry(1, "2026-01-05", BUY, "125", "0", "2.5", "50");
        var before = entry(2, "2026-01-05", DIVIDEND, "1", "0", null, null);
        var split = new Entry(null, 0, day, null, SPLIT, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("2.5"), null, "EODHD", ACME, true);
        var after = entry(3, "2026-01-06", DIVIDEND, "1", "0", null, null);
        var sale = entry(4, "2026-01-06", SELL, "150", "0", "5", "30");
        var closed = entry(5, "2026-01-06", DIVIDEND, "1", "0", null, null);
        var summary = summarize("example", "EUR", day, List.of(sale, closed, after, before, split, buy), Map.of());
        var units = summary.assetResults().getFirst().dividendQuantities();
        assertDecimal("2.5", units.get(before.id()));
        assertDecimal("5", units.get(after.id()));
        assertDecimal("0", units.get(closed.id()));
    }

    @Test
    void dividendQuantitiesAreOmittedForMissingOrUncertainHoldings() {
        var events = List.of(
                entry(1, "2026-01-01", DIVIDEND, "1", "0", null, null),
                entry(2, "2026-01-02", BUY, "25", "0", "1", "25"),
                entry(3, "2026-01-03", SELL, "50", "0", "2", "25"),
                entry(4, "2026-01-04", DIVIDEND, "1", "0", null, null));
        var summary = summarize("example", "EUR", LocalDate.of(2026, 1, 4), events, Map.of());
        assertTrue(summary.assetResults().getFirst().dividendQuantities().isEmpty());
    }

    @Test
    void virtualSplitsKeepMarketValueAndFifoBasisWithoutCreatingTransactions() {
        var day = LocalDate.of(2026, 1, 6);
        var buy = entry(1, "2026-01-05", BUY, "1000", "0", "10", "100");
        var automatic = new Entry(null, 0, day, null, SPLIT, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.TEN, null, "EODHD", ACME, true);
        var sale = entry(2, "2026-01-06", SELL, "600", "0", "12", "50");
        var reverse = new Entry(null, 0, day.plusDays(1), null, SPLIT, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("-4"), null, "EODHD", ACME, true);
        var events = List.of(buy, sale, automatic, reverse);
        var summary = summarize("example", "EUR", day.plusDays(1), events, Map.of());
        assertDecimal("4", summary.positions().getFirst().quantity());
        assertDecimal("400", summary.positions().getFirst().marketValue());
        assertDecimal("400", summary.positions().getFirst().costBasis());
        assertDecimal("0", summary.realizedProfit());
        var splits = summary.assetResults().getFirst().splits();
        assertEquals(2, splits.size());
        assertTrue(splits.getFirst().inCatalog());
        assertNull(splits.getFirst().transactionId());
        assertDecimal("20", splits.getFirst().afterUnits());
        assertDecimal("8", splits.getLast().beforeUnits());
        assertEquals(2, report("example", "EUR", 2026, day.plusDays(1), events).totals().transactionCount());
        var history = PortfolioHistory.calculate(day.minusDays(1), day.plusDays(1), events,
                List.of(quote("2026-01-05", "100"), quote("2026-01-06", "50")));
        assertDecimal("1000", history.points().getFirst().marketValue());
        assertDecimal("400", history.points().getLast().marketValue());
        var review = new Entry(null, 0, day, null, SPLIT, BigDecimal.ZERO, BigDecimal.ZERO,
                null, null, "EODHD", ACME, true);
        assertFalse(summarize("example", "EUR", day, List.of(buy, review), Map.of()).valuationComplete());
    }

    @Test
    void applies_fifo_and_keeps_split_basis_while_separating_cash_income_and_fees() {
        var entries = List.of(
                entry(1, "2025-11-02", DEPOSIT, "1000", "0", null, null),
                entry(2, "2025-11-03", BUY, "100", "1", "10", "10"),
                entry(3, "2026-01-03", BUY, "100", "2", "5", "20"),
                entry(5, "2026-02-13", SELL, "330", "1", "22", "15"),
                entry(4, "2026-02-13", SPLIT, "0", "0", "15", null),
                entry(6, "2026-02-14", DIVIDEND, "10", "0", null, null),
                entry(7, "2026-02-14", TAX, "3", "0", null, null),
                entry(8, "2026-02-14", INTEREST, "2", "0", null, null),
                entry(9, "2026-02-14", TAX_REFUND, "1", "0", null, null));
        LocalDate asOf = LocalDate.parse("2026-10-01");
        var mark = new PortfolioViews.Valuation(new BigDecimal("16"), LocalDate.parse("2026-02-14"), "MARKET", "MANUAL", false);
        var summary = summarize("example", "EUR", asOf, entries, Map.of(ACME.id(), mark));
        var position = summary.positions().getFirst();

        assertDecimal("1136", summary.cash());
        assertDecimal("1000", summary.netContributions());
        assertDecimal("207.6", summary.realizedProfit());
        assertDecimal("8", position.quantity());
        assertDecimal("81.60", position.costBasis());
        assertDecimal("46.4", position.unrealizedProfit());
        assertDecimal("1264", summary.totalValue());
        assertDecimal("10", summary.dividends());
        assertDecimal("2", summary.interest());
        assertDecimal("3", summary.taxPaid());
        assertDecimal("1", summary.taxRefunded());
        assertDecimal("4", summary.fees());
        assertTrue(summary.valuationComplete());
        assertTrue(summary.realizedProfitComplete());

        var year = report("example", "EUR", 2026, asOf, entries);
        assertDecimal("899", year.openingCash());
        assertDecimal("1136", year.closingCash());
        assertDecimal("207.6", year.totals().realizedProfit());
        assertDecimal("207.6", year.months().get(1).totals().realizedProfit());
        assertEquals(1, year.realizedTrades().size());
        assertFalse(year.completeYear());

        var asset = summary.assetResults().getFirst();
        assertDecimal("264", asset.totalProfit());
        assertDecimal("203", asset.buyCosts());
        assertDecimal("329", asset.soldProceeds());
        assertDecimal("4", asset.tradeFees());
        assertDecimal("0", asset.fees());
        var openLot = asset.openLots().getFirst();
        assertEquals(LocalDate.parse("2026-01-03"), openLot.date());
        assertDecimal("8", openLot.quantity());
        assertDecimal("10.2", openLot.unitCost());
        assertDecimal("46.4", openLot.unrealizedProfit());
        assertEquals(year.realizedTrades(), summary.realizedTrades());
    }

    @Test
    void values_remaining_shares_of_each_purchase_at_the_same_portfolio_mark() {
        var date = LocalDate.parse("2026-03-16");
        var entries = List.of(
                entry(1, "2026-03-10", BUY, "200", "2", "2", "100"),
                entry(2, "2026-03-11", BUY, "360", "0", "3", "120"),
                entry(3, "2026-03-12", SELL, "125", "0", "1", "125"));
        var mark = new PortfolioViews.Valuation(new BigDecimal("132"), date, "MARKET", "MANUAL", false);
        var summary = summarize("example", "EUR", date, entries, Map.of(ACME.id(), mark));

        var lots = summary.assetResults().getFirst().openLots();
        assertEquals(2, lots.size());
        assertDecimal("1", lots.getFirst().quantity());
        assertDecimal("101", lots.getFirst().unitCost());
        assertDecimal("31", lots.getFirst().unrealizedProfit());
        assertDecimal("3", lots.getLast().quantity());
        assertDecimal("36", lots.getLast().unrealizedProfit());
        assertDecimal("10", lots.getLast().returnPct());
        assertDecimal("67", summary.positions().getFirst().unrealizedProfit());
    }

    @Test
    void adjusts_a_pre_split_last_price_without_adjusting_post_split_market_quotes() {
        var entries = List.of(
                entry(1, "2026-03-10", BUY, "102", "0", "2", "51"),
                entry(2, "2026-03-11", SPLIT, "0", "0", "1", null));
        LocalDate splitDate = LocalDate.parse("2026-03-11");
        var tradeOnly = summarize("example", "EUR", splitDate, entries, Map.of()).positions().getFirst();
        assertDecimal("34", tradeOnly.valuation().price());
        assertTrue(tradeOnly.valuation().splitAdjusted());
        assertDecimal("102", tradeOnly.marketValue());

        var quote = new PortfolioViews.Valuation(new BigDecimal("40"), splitDate, "MARKET", "MANUAL", false);
        var quoted = summarize("example", "EUR", splitDate, entries, Map.of(ACME.id(), quote)).positions().getFirst();
        assertDecimal("120", quoted.marketValue());
        assertFalse(quoted.valuation().splitAdjusted());
    }

    @Test
    void flags_incomplete_trade_history_without_inventing_a_short_position_or_a_gain() {
        LocalDate asOf = LocalDate.parse("2026-07-01");
        var sell = entry(1, "2026-06-02", SELL, "40", "1", "4", "10");
        var closed = summarize("example", "EUR", asOf, List.of(sell), Map.of());
        assertFalse(closed.valuationComplete());
        assertFalse(closed.realizedProfitComplete());
        assertNull(closed.totalValue());
        assertTrue(closed.positions().isEmpty());
        assertDecimal("39", closed.cash());
        assertEquals("UNMATCHED_SALE", closed.warnings().getFirst().code());

        var buy = entry(2, "2026-06-03", BUY, "100", "0", "5", "20");
        var later = summarize("example", "EUR", asOf, List.of(sell, buy), Map.of());
        assertDecimal("0", later.realizedProfit());
        assertFalse(later.realizedProfitComplete());
        assertFalse(later.valuationComplete());
        assertDecimal("5", later.positions().getFirst().quantity());
        assertNull(later.positions().getFirst().costBasis());
        assertFalse(later.positions().getFirst().basisComplete());
        assertDecimal("5", later.assetResults().getFirst().quantity());
        assertTrue(later.assetResults().getFirst().openLots().isEmpty());

        var nextSell = entry(3, "2026-06-05", SELL, "50", "0", "2", "25");
        var next = summarize("example", "EUR", asOf, List.of(sell, buy, nextSell), Map.of());
        assertDecimal("3", next.positions().getFirst().quantity());
        assertFalse(next.valuationComplete());
        assertTrue(next.realizedTrades().isEmpty());
        assertFalse(report("example", "EUR", 2026, asOf, List.of(sell, buy, nextSell)).realizedProfitComplete());
    }

    @Test
    void an_unmatched_split_does_not_report_a_complete_empty_portfolio() {
        var date = LocalDate.parse("2026-03-11");
        var split = entry(1, date.toString(), SPLIT, "0", "0", "10", null);
        var summary = summarize("example", "EUR", date, List.of(split), Map.of());

        assertTrue(summary.positions().isEmpty());
        assertFalse(summary.valuationComplete());
        assertNull(summary.marketValue());
        assertNull(summary.totalValue());
        assertEquals("UNMATCHED_SPLIT", summary.warnings().getFirst().code());
        assertFalse(summary.assetResults().getFirst().basisComplete());

        var history = PortfolioHistory.calculate(date.minusDays(1), date.plusDays(1), List.of(split), List.of());
        assertTrue(history.points().getFirst().complete());
        assertDecimal("0", history.points().getFirst().value());
        assertFalse(history.points().get(1).complete());
        assertNull(history.points().get(1).value());
        assertFalse(history.points().getLast().complete());
    }

    @Test
    void daily_history_uses_market_quotes_and_removes_external_flows_from_returns() {
        var from = LocalDate.parse("2025-12-31");
        var to = LocalDate.parse("2026-01-02");
        var entries = List.of(entry(1, "2025-12-30", DEPOSIT, "100", "0", null, null),
                entry(2, "2025-12-30", BUY, "100", "0", "1", "100"),
                entry(3, "2026-01-02", DEPOSIT, "10", "0", null, null),
                entry(4, "2026-01-03", DEPOSIT, "500", "0", null, null));
        var quotes = List.of(quote("2025-12-30", "100"), quote("2026-01-01", "110"), quote("2026-01-02", "88"));
        var history = PortfolioHistory.calculate(from, to, entries, quotes);

        assertEquals(List.of(from, from.plusDays(1), to), history.points().stream().map(PortfolioViews.HistoryPoint::date).toList());
        assertTrue(history.points().stream().allMatch(PortfolioViews.HistoryPoint::complete));
        assertDecimal("100", history.points().getFirst().value());
        assertDecimal("0", history.points().getFirst().returnPct());
        assertDecimal("10", history.points().get(1).returnPct());
        assertDecimal("98", history.points().getLast().value());
        assertDecimal("10", history.points().getLast().cash());
        assertDecimal("88", history.points().getLast().marketValue());
        assertDecimal("110", history.points().getLast().netContributions());
        assertDecimal("-12", history.points().getLast().returnPct());
        assertDecimal("-20", history.points().getLast().drawdownPct());
        assertDecimal("10", history.statistics().netFlows());
        assertDecimal("-12", history.statistics().profit());

        var startFunding = List.of(entry(1, "2026-01-01", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-01", FEE, "1", "0", null, null));
        var funded = PortfolioHistory.calculate(from, to, startFunding, List.of());
        assertNull(funded.points().getFirst().returnPct());
        assertDecimal("-1", funded.points().getLast().returnPct());
        assertDecimal("-1", funded.points().getLast().drawdownPct());
    }

    @Test
    void daily_history_keeps_booked_dividends_and_interest_separate_from_external_flows() {
        var from = LocalDate.parse("2026-01-30");
        var to = LocalDate.parse("2026-02-01");
        var entries = List.of(entry(1, "2026-01-29", INTEREST, "10", "0", null, null),
                entry(2, "2026-01-31", DIVIDEND, "7.20", "0", null, null),
                entry(3, "2026-01-31", DIVIDEND, "0.15", "0", null, null),
                entry(4, "2026-01-31", INTEREST, "0.20", "0", null, null),
                entry(5, "2026-02-01", DEPOSIT, "20", "0", null, null));
        var points = PortfolioHistory.calculate(from, to, entries, List.of()).points();

        assertDecimal("0", points.getFirst().interest());
        assertDecimal("7.35", points.get(1).dividends());
        assertDecimal("0.20", points.get(1).interest());
        assertDecimal("0", points.get(1).netContributions());
        assertDecimal("0", points.getLast().dividends());
        assertDecimal("0", points.getLast().interest());
        assertDecimal("20", points.getLast().netContributions());
    }

    @Test
    void later_prices_restart_the_chart_without_backfilling_or_claiming_a_full_period_return() {
        var from = LocalDate.parse("2026-01-01");
        var to = LocalDate.parse("2026-01-08");
        var entries = List.of(entry(1, from.toString(), DEPOSIT, "100", "0", null, null),
                entry(2, from.toString(), BUY, "100", "0", "1", "100"));
        var quotes = List.of(quote("2026-01-02", "100"), quote(to.toString(), "125"), quote("2026-01-09", "999"));
        var history = PortfolioHistory.calculate(from, to, entries, quotes);

        assertNull(history.points().getFirst().value());
        assertDecimal("0", history.points().getFirst().cash());
        assertNull(history.points().getFirst().marketValue());
        assertFalse(history.points().getFirst().complete());
        assertDecimal("100", history.points().get(5).value());
        assertDecimal("100", history.points().get(6).value());
        assertNull(history.points().getFirst().returnPct());
        assertDecimal("0", history.points().get(1).returnPct());
        assertDecimal("125", history.points().getLast().value());
        assertTrue(history.points().getLast().complete());
        assertDecimal("25", history.points().getLast().returnPct());
        assertDecimal("0", history.points().getLast().drawdownPct());
        assertNull(history.statistics().returnPct());
        assertNull(history.statistics().maxDrawdown());
        assertEquals(1, history.statistics().incompleteDays());
        assertEquals(List.of("MISSING_MARKET_PRICE", "STALE_MARKET_PRICE", "RETURN_RESTART"),
                history.warnings().stream().map(PortfolioViews.Warning::code).toList());
        assertEquals(from.plusDays(6), history.warnings().get(1).date());
        assertEquals(from.plusDays(1), history.warnings().getLast().date());

        var anchored = PortfolioHistory.calculate(from.plusDays(1), to, entries, quotes);
        assertDecimal("0", anchored.points().getFirst().returnPct());
        assertDecimal("25", anchored.points().getLast().returnPct());
        assertEquals(0, anchored.statistics().incompleteDays());
        assertDecimal("25", anchored.statistics().profit());
        assertDecimal("25", anchored.statistics().returnPct());
        assertDecimal("0", anchored.statistics().maxDrawdown());
        assertNull(anchored.statistics().volatility());
    }

    @Test
    void a_year_of_returns_survives_two_five_day_quote_gaps_including_the_final_day() {
        var from = LocalDate.parse("2025-12-14");
        var to = LocalDate.parse("2026-12-14");
        var entries = List.of(entry(1, "2025-12-11", DEPOSIT, "100", "0", null, null),
                entry(2, "2025-12-11", BUY, "100", "0", "1", "100"));
        var quotes = from.datesUntil(to.plusDays(1))
                .filter(day -> day.isBefore(LocalDate.parse("2025-12-24")) || day.isAfter(LocalDate.parse("2025-12-28")))
                .filter(day -> day.isBefore(LocalDate.parse("2026-12-10")))
                .map(day -> quote(day.toString(), day.getYear() == 2025 ? "100" : "110")).toList();
        var result = PortfolioHistory.calculate(from, to, entries, quotes);

        assertEquals(366, result.points().size());
        assertTrue(result.points().stream().allMatch(point -> point.complete()
                && point.returnPct() != null && point.drawdownPct() != null));
        assertEquals(1, result.warnings().size());
        assertEquals(LocalDate.parse("2025-12-28"), result.warnings().getFirst().date());
        assertDecimal("110", result.statistics().closingValue());
        assertDecimal("10", result.statistics().returnPct());
        assertDecimal("0", result.statistics().maxDrawdown());
        assertEquals(11, result.statistics().volatilityMonths());
        assertNotNull(result.statistics().volatility());
    }

    @Test
    void return_and_drawdown_continue_across_missing_prices_without_inventing_daily_values() {
        var from = LocalDate.parse("2026-01-01");
        var entries = List.of(entry(1, "2026-01-01", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-02", INTEREST, "10", "0", null, null),
                entry(3, "2026-01-03", BUY, "100", "0", "1", "100"),
                entry(4, "2026-01-05", DEPOSIT, "15", "0", null, null));
        var quotes = List.of(quote("2026-01-05", "89"));
        var result = PortfolioHistory.calculate(from, from.plusDays(4), entries, quotes);

        assertEquals(2, result.statistics().incompleteDays());
        assertDecimal("10", result.points().get(1).returnPct());
        assertNull(result.points().get(2).returnPct());
        assertNull(result.points().get(3).drawdownPct());
        assertDecimal("114", result.points().getLast().value());
        assertDecimal("-1", result.statistics().returnPct());
        assertDecimal("-10", result.statistics().maxDrawdown());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void a_flow_during_a_gap_rebases_the_chart_and_keeps_complete_months_for_volatility() {
        var from = LocalDate.parse("2025-12-31");
        var entries = List.of(entry(1, "2025-12-31", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-15", INTEREST, "10", "0", null, null),
                entry(3, "2026-02-01", BUY, "100", "0", "1", "100"),
                entry(4, "2026-02-02", DEPOSIT, "10", "0", null, null));
        var quotes = List.of(quote("2026-02-03", "80"), quote("2026-03-04", "90"));
        var result = PortfolioHistory.calculate(from, LocalDate.parse("2026-04-30"), entries, quotes);

        assertEquals(2, result.statistics().incompleteDays());
        assertNull(result.statistics().returnPct());
        assertNull(result.statistics().maxDrawdown());
        assertEquals(LocalDate.parse("2026-02-03"), result.warnings().getLast().date());
        assertEquals("RETURN_RESTART", result.warnings().getLast().code());
        assertDecimal("0", result.points().get(34).returnPct());
        assertDecimal("10", result.points().getLast().returnPct());
        assertDecimal("0", result.points().getLast().drawdownPct());
        assertEquals(3, result.statistics().volatilityMonths());
        assertNotNull(result.statistics().volatility());
    }

    @Test
    void old_quotes_cross_years_and_splits_before_the_requested_period_without_expiring() {
        var from = LocalDate.parse("2026-01-01");
        var end = LocalDate.parse("2026-12-14");
        var entries = List.of(entry(1, "2023-12-01", DEPOSIT, "100", "0", null, null),
                entry(2, "2023-12-01", BUY, "100", "0", "2", "50"),
                entry(3, "2024-06-01", SPLIT, "0", "0", "2", null),
                entry(4, "2025-01-01", SPLIT, "0", "0", "4", null));
        var old = quote("2023-12-02", "60");
        var quotes = List.of(quote("2026-12-15", "999"), quote("2026-11-30", "18"), old, quote("2023-12-01", "50"));
        var result = PortfolioHistory.calculate(from, end, entries, quotes);

        assertDecimal("120", result.statistics().openingValue());
        assertDecimal("144", result.statistics().closingValue());
        assertDecimal("20", result.statistics().returnPct());
        assertEquals(0, result.statistics().incompleteDays());
        assertTrue(result.points().stream().allMatch(point -> point.returnPct() != null && point.drawdownPct() != null));
        assertEquals(1, result.warnings().size());
        assertEquals("STALE_MARKET_PRICE", result.warnings().getFirst().code());
        assertEquals(from, result.warnings().getFirst().date());
        var summary = summarize("example", "EUR", from, entries, Map.of(ACME.id(), old.valuation()));
        assertDecimal("120", summary.totalValue());
        assertTrue(summary.valuationComplete());
        assertEquals("STALE_MARKET_PRICE", summary.warnings().getFirst().code());
        var years = PortfolioAnnualComparison.calculate(end, entries, quotes);
        assertEquals(4, years.size());
        assertTrue(years.getFirst().staleMarketPrice());
        assertDecimal("120", years.get(1).closingValue());
        assertDecimal("144", years.getFirst().closingValue());
        assertDecimal("20", years.getFirst().returnPct());
    }

    @Test
    void history_statistics_measure_only_full_calendar_months_and_keep_decimal_bookings() {
        var from = LocalDate.parse("2025-12-31");
        var to = LocalDate.parse("2026-04-15");
        var entries = List.of(entry(1, "2025-12-31", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-31", INTEREST, "10", "0", null, null),
                entry(3, "2026-02-28", FEE, "5.50", "0", null, null),
                entry(4, "2026-04-01", DEPOSIT, "10.123456789012345678", "0", null, null));
        var history = PortfolioHistory.calculate(from, to, entries, List.of());
        var stats = history.statistics();

        assertDecimal("0", history.points().getLast().marketValue());
        assertDecimal("114.623456789012345678", history.points().getLast().cash());
        assertDecimal("100", stats.openingValue());
        assertDecimal("114.623456789012345678", stats.closingValue());
        assertDecimal("10.123456789012345678", stats.netFlows());
        assertDecimal("4.5", stats.profit());
        assertDecimal("4.5", stats.returnPct());
        assertDecimal("-5", stats.maxDrawdown());
        assertEquals(0, stats.incompleteDays());
        assertEquals(3, stats.volatilityMonths());
        assertDecimal("26.4575131106", stats.volatility().setScale(10, RoundingMode.HALF_UP));

        var withoutPreviousDecember = PortfolioHistory.calculate(from.plusDays(1), to, entries, List.of()).statistics();
        assertEquals(2, withoutPreviousDecember.volatilityMonths());
        assertNull(withoutPreviousDecember.volatility());
    }

    @Test
    void history_adjusts_a_carried_quote_for_the_split_until_a_new_close_arrives() {
        var from = LocalDate.parse("2026-03-10");
        var to = from.plusDays(2);
        var entries = List.of(entry(1, from.toString(), DEPOSIT, "100", "0", null, null),
                entry(2, from.toString(), BUY, "100", "0", "2", "50"),
                entry(3, "2026-03-11", SPLIT, "0", "0", "2", null));
        var history = PortfolioHistory.calculate(from, to, entries, List.of(quote(from.toString(), "50"), quote(to.toString(), "30")));

        assertDecimal("100", history.points().get(1).value());
        assertDecimal("0", history.points().get(1).returnPct());
        assertDecimal("120", history.points().getLast().value());
        assertDecimal("20", history.points().getLast().returnPct());
    }

    @Test
    void compares_years_from_the_previous_year_close_and_keeps_gaps_separate_from_booked_taxes() {
        var date = LocalDate.parse("2026-01-05");
        var entries = List.of(
                entry(1, "2025-12-24", DEPOSIT, "1000", "0", null, null),
                entry(2, "2025-12-24", BUY, "100", "0", "1", "100"),
                entry(3, "2026-01-02", DEPOSIT, "500", "0", null, null),
                entry(4, "2026-01-03", TAX, "3", "0", null, null),
                entry(5, "2026-01-03", TAX_REFUND, "1", "0", null, null));
        var quotes = List.of(quote("2025-12-30", "110"), quote("2026-01-03", "110"), quote("2026-01-05", "120"));
        var comparison = PortfolioAnnualComparison.calculate(date, entries, quotes);

        assertEquals(List.of(2026, 2025), comparison.stream().map(PortfolioViews.AnnualComparison::year).toList());
        var current = comparison.getFirst();
        assertEquals(date, current.through());
        assertFalse(current.completeYear());
        assertDecimal("1518", current.closingValue());
        assertDecimal("508", current.change());
        assertDecimal("50.30", current.changePct().setScale(2, RoundingMode.HALF_UP));
        assertDecimal("0.53", current.returnPct().setScale(2, RoundingMode.HALF_UP));
        assertDecimal("500", current.netContributions());
        assertDecimal("3", current.taxPaid());
        assertDecimal("1", current.taxRefunded());

        var previous = comparison.getLast();
        assertTrue(previous.completeYear());
        assertDecimal("1010", previous.closingValue());
        assertDecimal("1010", previous.change());
        assertNull(previous.changePct());
        assertNull(previous.returnPct());
        assertDecimal("0", previous.taxPaid());

        var withoutQuote = PortfolioAnnualComparison.calculate(date, entries, List.of(quote("2025-12-30", "110"))).getFirst();
        assertDecimal("1508", withoutQuote.closingValue());
        assertDecimal("498", withoutQuote.change());
        assertDecimal("0", withoutQuote.priceProfit());
        assertTrue(withoutQuote.staleMarketPrice());
        assertDecimal("500", withoutQuote.deposits());
        assertDecimal("3", withoutQuote.taxPaid());
    }

    @Test
    void annual_price_profit_combines_realized_and_unrealized_gains_without_other_cash_effects() {
        var date = LocalDate.parse("2026-01-15");
        var entries = List.of(
                entry(1, "2025-12-29", DEPOSIT, "1000", "0", null, null),
                entry(2, "2025-12-29", BUY, "160", "0", "2", "80"),
                entry(3, "2026-01-02", DEPOSIT, "500", "1", null, null),
                entry(4, "2026-01-03", WITHDRAWAL, "100", "1", null, null),
                entry(5, "2026-01-04", BUY, "220", "4", "2", "110"),
                entry(6, "2026-01-05", SELL, "125", "3", "1", "125"),
                entry(7, "2026-01-06", DIVIDEND, "8", "1", null, null),
                entry(8, "2026-01-07", INTEREST, "4", "1", null, null),
                entry(9, "2026-01-08", FEE, "9", "2", null, null),
                entry(10, "2026-01-09", TAX, "4", "0", null, null),
                entry(11, "2026-01-10", TAX_REFUND, "2", "1", null, null),
                entry(12, "2026-01-16", DEPOSIT, "900", "0", null, null));
        var quotes = List.of(quote("2025-12-30", "100"), quote("2026-01-15", "120"));
        var year = PortfolioAnnualComparison.calculate(date, entries, quotes).getFirst();

        assertDecimal("500", year.deposits());
        assertDecimal("100", year.withdrawals());
        assertDecimal("400", year.netContributions());
        assertDecimal("452", year.change());
        assertDecimal("65", year.priceProfit());
        assertDecimal("4", year.taxPaid());
        assertDecimal("2", year.taxRefunded());
        assertNotNull(year.returnPct());
        assertTrue(year.staleMarketPrice());
    }

    @Test
    void staleFxWarnsWithoutInterruptingThePortfolioOrItsReturns() {
        var day = LocalDate.of(2026, 1, 5);
        var entries = List.of(entry(1, "2026-01-05", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-05", BUY, "100", "0", "4", "25"));
        var fx = new PortfolioViews.FxConversion("USD", new BigDecimal("30"), new BigDecimal("0.9"),
                day.minusDays(4), "MANUAL");
        var first = new PortfolioViews.Valuation(new BigDecimal("27"), day, "MARKET", "TEST", false, fx);
        var next = new PortfolioViews.Valuation(new BigDecimal("27"), day.plusDays(1), "MARKET", "TEST", false, fx);
        var quotes = List.of(new PortfolioHistory.Quote(ACME.id(), first), new PortfolioHistory.Quote(ACME.id(), next));
        var fresh = summarize("example", "EUR", day, entries, Map.of(ACME.id(), first));
        assertTrue(fresh.warnings().isEmpty());
        assertFalse(PortfolioAnnualComparison.calculate(day, entries, quotes).getFirst().staleFx());

        var end = day.plusDays(2);
        var carried = summarize("example", "EUR", end, entries, Map.of(ACME.id(), next));
        assertTrue(carried.valuationComplete());
        assertDecimal("108", carried.totalValue());
        assertEquals(fx, carried.positions().getFirst().valuation().fx());
        assertEquals("STALE_FX_RATE", carried.warnings().getFirst().code());
        assertEquals(ACME.id(), carried.warnings().getFirst().instrumentId());

        var history = PortfolioHistory.calculate(day, end, entries, quotes);
        assertEquals(0, history.statistics().incompleteDays());
        assertDecimal("108", history.statistics().closingValue());
        assertDecimal("0", history.statistics().returnPct());
        assertEquals(1, history.warnings().size());
        assertEquals("STALE_FX_RATE", history.warnings().getFirst().code());
        assertEquals(day.plusDays(1), history.warnings().getFirst().date());
        var year = PortfolioAnnualComparison.calculate(end, entries, quotes).getFirst();
        assertTrue(year.staleFx());
        assertDecimal("108", year.closingValue());
        assertDecimal("8", year.priceProfit());
    }

    @Test
    void opensWithCatalogSplitAndPreservesFxEvidenceOnAdjustedQuotes() {
        var day = LocalDate.of(2026, 1, 6);
        var buy = entry(1, "2026-01-02", BUY, "100", "0", "4", "25");
        var sale = entry(2, "2026-01-06", SELL, "60", "0", "3", "20");
        var split = new Entry(UUID.randomUUID(), 3, day, null, SPLIT, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("4"), null, "MANUAL", ACME, true);
        var fx = new PortfolioViews.FxConversion("USD", new BigDecimal("30"), new BigDecimal("0.9"),
                day.minusDays(2), "MANUAL");
        var mark = new PortfolioViews.Valuation(new BigDecimal("27"), day.minusDays(1), "MARKET", "TEST", false, fx);
        var adjusted = summarize("example", "EUR", day, List.of(split, buy), Map.of(ACME.id(), mark));
        var valuation = adjusted.positions().getFirst().valuation();
        assertTrue(valuation.splitAdjusted());
        assertEquals(fx, valuation.fx());
        assertDecimal("13.5", valuation.price());
        var sold = summarize("example", "EUR", day, List.of(buy, sale, split), Map.of());
        assertDecimal("5", sold.positions().getFirst().quantity());
        assertDecimal("62.5", sold.positions().getFirst().costBasis());
        assertDecimal("22.5", sold.realizedProfit());
    }

    @Test
    void januaryFlowsAreNotPerformance() {
        var entries = List.of(entry(1, "2025-12-31", DEPOSIT, "100", "0", null, null),
                entry(2, "2026-01-01", DEPOSIT, "80", "0", null, null),
                entry(3, "2026-01-31", WITHDRAWAL, "10", "0", null, null));
        var year = PortfolioAnnualComparison.calculate(LocalDate.of(2026, 1, 31), entries, List.of())
                .stream().filter(row -> row.year() == 2026).findFirst().orElseThrow();
        assertDecimal("170", year.closingValue());
        assertDecimal("70", year.netContributions());
        assertDecimal("0", year.returnPct());
        assertFalse(year.completeYear());
    }

    @Test
    void fractionalPositionClosesWithoutLosingItsRealizedResult() {
        var rows = List.of(entry(1, "2026-01-01", DEPOSIT, "1", "0", null, null),
                entry(2, "2026-01-02", BUY, "1", "0", "0.0000000000001", "10000000000000"),
                entry(3, "2026-01-03", SELL, "3", "0.1", "0.0000000000001", "30000000000000"));
        var open = summarize("example", "EUR", LocalDate.of(2026, 1, 2), rows, Map.of());
        assertDecimal("0.0000000000001", open.positions().getFirst().quantity());
        assertDecimal("1", open.totalValue());
        var closed = summarize("example", "EUR", LocalDate.of(2026, 1, 3), rows, Map.of());
        assertTrue(closed.positions().isEmpty());
        assertDecimal("1.9", closed.assetResults().getFirst().realizedProfit());
        assertDecimal("1.9", closed.assetResults().getFirst().totalProfit());
    }

    @Test
    void microsecondSplitAllocatesFifoCostsInBrokerOrder() {
        var day = LocalDate.of(2026, 3, 16);
        var rows = List.of(entry(1, day.toString(), BUY, "200", "1", "2", "100"),
                entry(2, day.toString(), BUY, "240", "1", "3", "80"),
                entry(3, day.toString(), SPLIT, "0", "0", "5", null),
                entry(4, day.toString(), SELL, "300", "0", "5", "60")).reversed().stream()
                .map(e -> new Entry(e.id(), 5 - e.sequence(), day, e.timestamp().plusNanos(100000 * e.sequence()),
                        e.type(), e.amount(), e.fee(), e.quantity(), e.unitPrice(), e.source(), ACME)).toList();
        var result = summarize("example", "EUR", day, rows, Map.of());
        assertDecimal("5", result.positions().getFirst().quantity());
        assertDecimal("200.8333", result.positions().getFirst().costBasis().setScale(4, RoundingMode.HALF_UP));
        assertDecimal("58.8333", result.realizedProfit().setScale(4, RoundingMode.HALF_UP));
    }

    private static PortfolioHistory.Quote quote(String date, String price) {
        return new PortfolioHistory.Quote(ACME.id(), new PortfolioViews.Valuation(new BigDecimal(price),
                LocalDate.parse(date), "MARKET", "MANUAL", false));
    }

    private static Entry entry(long sequence, String date, BookingType type, String amount, String fee, String quantity, String price) {
        Instrument instrument = switch (type) {
            case BUY, SELL, SPLIT, DIVIDEND -> ACME;
            default -> null;
        };
        return new Entry(new UUID(0, sequence), sequence, LocalDate.parse(date),
                OffsetDateTime.parse(date + "T09:00:00Z"), type, new BigDecimal(amount), new BigDecimal(fee),
                quantity == null ? null : new BigDecimal(quantity), price == null ? null : new BigDecimal(price), "MANUAL", instrument);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
    }
}
