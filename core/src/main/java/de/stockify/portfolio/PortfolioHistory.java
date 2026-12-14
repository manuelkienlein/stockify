package de.stockify.portfolio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static de.stockify.portfolio.PortfolioEngine.Entry;
import static de.stockify.portfolio.PortfolioEngine.cashMovement;
import static de.stockify.portfolio.PortfolioEngine.externalFlow;
import static de.stockify.portfolio.PortfolioEngine.through;
import static de.stockify.portfolio.PortfolioViews.*;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;

final class PortfolioHistory {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(12);
    private static final MathContext DIVISION = MathContext.DECIMAL128;

    record Quote(String instrumentId, Valuation valuation) {
        LocalDate date() {
            return valuation.date();
        }
    }

    static List<Quote> orderedQuotes(List<Quote> quotes) {
        return quotes.stream().sorted(Comparator.comparing(Quote::date)).toList();
    }

    private PortfolioHistory() {}

    static History calculate(LocalDate from, LocalDate to, List<Entry> ledger, List<Quote> marketQuotes) {
        var book = new PortfolioEngine.Book(Map.of());
        var entries = through(ledger, to);
        var quotes = orderedQuotes(marketQuotes);
        var points = new ArrayList<HistoryPoint>();
        var priceWarnings = new LinkedHashMap<String, Warning>();
        var performance = new ReturnIndex();

        BigDecimal cash = ZERO;
        BigDecimal contributions = ZERO;
        int nextEntry = 0;
        int nextQuote = 0;

        // Seed the last close for each instrument. As in the summary, the ledger replay
        // adjusts a seed only for splits strictly after its original quote date.
        while (nextQuote < quotes.size() && quotes.get(nextQuote).date().isBefore(from)) {
            book.observe(quotes.get(nextQuote++));
        }
        while (nextEntry < entries.size() && entries.get(nextEntry).date().isBefore(from)) {
            Entry entry = entries.get(nextEntry++);
            book.apply(entry);
            cash = cash.add(cashMovement(entry));
            contributions = contributions.add(externalFlow(entry));
        }

        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            BigDecimal dailyFlow = ZERO;
            BigDecimal dividends = ZERO;
            BigDecimal interest = ZERO;
            while (nextEntry < entries.size() && entries.get(nextEntry).date().equals(day)) {
                Entry entry = entries.get(nextEntry++);
                book.apply(entry);
                cash = cash.add(cashMovement(entry));
                dailyFlow = dailyFlow.add(externalFlow(entry));
                switch (entry.type()) {
                    case DIVIDEND -> dividends = dividends.add(entry.amount());
                    case INTEREST -> interest = interest.add(entry.amount());
                    default -> {}
                }
            }
            contributions = contributions.add(dailyFlow);

            // End-of-day observations follow all bookings on that date, including splits.
            while (nextQuote < quotes.size() && quotes.get(nextQuote).date().equals(day)) {
                book.observe(quotes.get(nextQuote++));
            }

            BigDecimal market = book.marketValue(day, priceWarnings);
            BigDecimal value = market == null ? null : cash.add(market);
            performance.record(day, value, dailyFlow);
            points.add(new HistoryPoint(day, value, cash, market, contributions, dividends, interest,
                    value == null ? null : performance.totalReturn(), value == null ? null : performance.drawdown(), market != null));
        }

        var warnings = new ArrayList<>(book.warnings());
        warnings.addAll(priceWarnings.values());
        warnings.addAll(performance.restarts);
        return new History(from, to, List.copyOf(points), List.copyOf(warnings),
                statistics(points, performance.restarts.isEmpty()));
    }

    private static HistoryStatistics statistics(List<HistoryPoint> points, boolean continuous) {
        HistoryPoint first = points.getFirst();
        HistoryPoint last = points.getLast();
        int incompleteDays = Math.toIntExact(points.stream().filter(point -> !point.complete()).count());
        BigDecimal returnPct = continuous ? last.returnPct() : null;
        BigDecimal netFlows = last.netContributions().subtract(first.netContributions());
        BigDecimal profit = first.value() == null || last.value() == null
                ? null : last.value().subtract(first.value()).subtract(netFlows);
        BigDecimal maxDrawdown = returnPct == null ? null : points.stream().map(HistoryPoint::drawdownPct)
                .filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
        List<BigDecimal> returns = monthlyReturns(points);
        return new HistoryStatistics(first.value(), last.value(), incompleteDays, returnPct, netFlows, maxDrawdown,
                annualizedVolatility(returns), returns.size(), profit);
    }

    private static List<BigDecimal> monthlyReturns(List<HistoryPoint> points) {
        var result = new ArrayList<BigDecimal>();
        HistoryPoint previousMonthEnd = null;
        for (HistoryPoint point : points) {
            LocalDate date = point.date();
            if (point.returnPct() == null) {
                previousMonthEnd = null;
                continue;
            }
            if (date.getDayOfMonth() != date.lengthOfMonth()) continue;

            LocalDate expectedBaseline = date.withDayOfMonth(1).minusDays(1);
            if (previousMonthEnd != null && previousMonthEnd.date().equals(expectedBaseline)) {
                BigDecimal baselineReturnPct = previousMonthEnd.returnPct();
                BigDecimal denominator = HUNDRED.add(baselineReturnPct);
                if (denominator.signum() > 0) {
                    result.add(point.returnPct().subtract(baselineReturnPct).multiply(HUNDRED).divide(denominator, DIVISION));
                }
            }
            previousMonthEnd = point;
        }
        return result;
    }

    private static BigDecimal annualizedVolatility(List<BigDecimal> months) {
        if (months.size() < 3) return null;
        BigDecimal mean = months.stream().reduce(ZERO, BigDecimal::add).divide(BigDecimal.valueOf(months.size()), DIVISION);
        BigDecimal squaredDeviations = months.stream().map(month -> month.subtract(mean).pow(2)).reduce(ZERO, BigDecimal::add);
        return squaredDeviations.multiply(MONTHS_PER_YEAR).divide(BigDecimal.valueOf(months.size() - 1), DIVISION).sqrt(DIVISION);
    }

    private static final class ReturnIndex {
        private BigDecimal previous;
        private BigDecimal index;
        private BigDecimal high = ONE;
        private boolean needsBaseline;
        private final List<Warning> restarts = new ArrayList<>();

        private void record(LocalDate day, BigDecimal value, BigDecimal flow) {
            if (value == null) {
                // A missing observation without an external cash flow does not change
                // the time-weighted factor between the two known valuations.
                if (previous == null || flow.signum() != 0) interrupt();
                return;
            }
            if (value.signum() < 0) {
                interrupt();
                return;
            }
            if (previous == null) {
                if (value.signum() > 0) index = ONE;
            } else if (previous.signum() > 0) {
                BigDecimal adjusted = value.subtract(flow);
                if (adjusted.signum() < 0) {
                    interrupt();
                    return;
                }
                multiply(adjusted.divide(previous, DIVISION));
            } else if (flow.signum() > 0) {
                multiply(value.divide(flow, DIVISION));
            } else if (value.signum() > 0) {
                interrupt();
                return;
            }
            previous = value;
            if (needsBaseline && index != null) {
                restarts.add(new Warning("RETURN_RESTART", null, null, day, null));
                needsBaseline = false;
            }
        }

        private void interrupt() {
            needsBaseline = true;
            previous = null;
            index = null;
            high = ONE;
        }

        private void multiply(BigDecimal factor) {
            index = index == null ? factor : index.multiply(factor, DIVISION);
            high = high.max(index);
        }

        private BigDecimal totalReturn() {
            return index == null ? null : index.subtract(ONE).multiply(HUNDRED);
        }

        private BigDecimal drawdown() {
            return index == null ? null : index.divide(high, DIVISION).subtract(ONE).multiply(HUNDRED);
        }
    }
}
