package de.stockify.portfolio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

        var quotesByYear = new HashMap<Integer, List<PortfolioHistory.Quote>>();
        for (var quote : quotes) {
            LocalDate date = quote.valuation().date();
            int year = date.getYear();
            quotesByYear.computeIfAbsent(year, ignored -> new ArrayList<>()).add(quote);
            if (!date.isBefore(openingDate(year + 1).minusDays(PortfolioHistory.MAX_QUOTE_AGE_DAYS))) {
                quotesByYear.computeIfAbsent(year + 1, ignored -> new ArrayList<>()).add(quote);
            }
        }

        var bookingsByYear = new HashMap<Integer, YearBookings>();
        for (var booking : entries) {
            bookingsByYear.computeIfAbsent(booking.date().getYear(), ignored -> new YearBookings()).record(booking);
        }

        var years = new ArrayList<AnnualComparison>();
        int firstYear = entries.getFirst().date().getYear();
        for (int year = asOf.getYear(); year >= firstYear; year--) {
            var yearEnd = LocalDate.of(year, 12, 31);
            var through = year == asOf.getYear() ? asOf : yearEnd;
            var history = PortfolioHistory.calculate(openingDate(year), through, entries,
                    quotesByYear.getOrDefault(year, List.of()));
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
                    bookings.deposits, bookings.withdrawals, priceProfit));
        }
        return List.copyOf(years);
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
