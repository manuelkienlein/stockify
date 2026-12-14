package de.stockify.portfolio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static de.stockify.portfolio.PortfolioEngine.Entry;
import static de.stockify.portfolio.PortfolioViews.AnnualComparison;
import static java.math.BigDecimal.ZERO;

final class PortfolioAnnualComparison {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PortfolioAnnualComparison() {}

    static LocalDate openingDate(int year) {
        return LocalDate.of(year - 1, 12, 31);
    }

    static List<AnnualComparison> calculate(LocalDate asOf, List<Entry> ledger, List<PortfolioHistory.Quote> quotes) {
        var entries = PortfolioEngine.through(ledger, asOf);
        if (entries.isEmpty()) return List.of();

        var orderedQuotes = PortfolioHistory.orderedQuotes(quotes);
        var latest = new HashMap<String, PortfolioHistory.Quote>();
        int nextQuote = 0;
        int firstYear = entries.getFirst().date().getYear();
        while (nextQuote < orderedQuotes.size() && orderedQuotes.get(nextQuote).date().getYear() < firstYear) {
            var quote = orderedQuotes.get(nextQuote++);
            latest.put(quote.instrumentId(), quote);
        }

        var bookingsByYear = new HashMap<Integer, YearBookings>();
        for (var booking : entries) {
            bookingsByYear.computeIfAbsent(booking.date().getYear(), ignored -> new YearBookings()).record(booking);
        }

        var years = new ArrayList<AnnualComparison>();
        for (int year = firstYear; year <= asOf.getYear(); year++) {
            var yearEnd = LocalDate.of(year, 12, 31);
            var through = year == asOf.getYear() ? asOf : yearEnd;
            // Keep the original quote date. History replays the ledger, including any intervening splits.
            var yearQuotes = new ArrayList<>(latest.values());
            while (nextQuote < orderedQuotes.size() && !orderedQuotes.get(nextQuote).date().isAfter(through)) {
                var quote = orderedQuotes.get(nextQuote++);
                yearQuotes.add(quote);
                latest.put(quote.instrumentId(), quote);
            }
            var history = PortfolioHistory.calculate(openingDate(year), through, entries, yearQuotes);
            var statistics = history.statistics();
            BigDecimal opening = statistics.openingValue();
            BigDecimal closing = statistics.closingValue();
            BigDecimal change = opening == null || closing == null ? null : closing.subtract(opening);
            BigDecimal changePct = change != null && opening.signum() > 0
                    ? change.multiply(HUNDRED).divide(opening, MathContext.DECIMAL128) : null;
            var bookings = bookingsByYear.getOrDefault(year, YearBookings.EMPTY);
            BigDecimal openingMarket = history.points().getFirst().marketValue();
            BigDecimal closingMarket = history.points().getLast().marketValue();
            BigDecimal priceProfit = openingMarket == null || closingMarket == null ? null
                    : closingMarket.subtract(openingMarket).add(bookings.grossTradeCash);
            years.add(new AnnualComparison(year, through, through.equals(yearEnd), closing, change, changePct,
                    statistics.returnPct(), statistics.netFlows(), bookings.taxPaid, bookings.taxRefunded,
                    bookings.deposits, bookings.withdrawals, priceProfit,
                    history.warnings().stream().anyMatch(warning -> PortfolioEngine.STALE_FX_RATE.equals(warning.code())),
                    history.warnings().stream().anyMatch(warning -> PortfolioEngine.STALE_MARKET_PRICE.equals(warning.code()))));
        }
        return List.copyOf(years.reversed());
    }

    private static final class YearBookings {
        private static final YearBookings EMPTY = new YearBookings();
        private BigDecimal deposits = ZERO;
        private BigDecimal withdrawals = ZERO;
        private BigDecimal grossTradeCash = ZERO;
        private BigDecimal taxPaid = ZERO;
        private BigDecimal taxRefunded = ZERO;

        void record(Entry entry) {
            switch (entry.type()) {
                case DEPOSIT -> deposits = deposits.add(entry.amount());
                case WITHDRAWAL -> withdrawals = withdrawals.add(entry.amount());
                case BUY, SELL -> grossTradeCash = grossTradeCash.add(PortfolioEngine.cashMovement(entry).add(entry.fee()));
                case TAX -> taxPaid = taxPaid.add(entry.amount());
                case TAX_REFUND -> taxRefunded = taxRefunded.add(entry.amount());
                default -> { }
            }
        }
    }
}
