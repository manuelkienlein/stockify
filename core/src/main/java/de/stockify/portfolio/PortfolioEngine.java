package de.stockify.portfolio;

import de.stockify.ledger.LedgerModels.BookingType;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static de.stockify.portfolio.PortfolioViews.*;
import static java.math.BigDecimal.ZERO;

final class PortfolioEngine {
    static final String STALE_FX_RATE = "STALE_FX_RATE";
    static final String STALE_MARKET_PRICE = "STALE_MARKET_PRICE";
    private static final int WARNING_AFTER_DAYS = 4;
    private static final MathContext DIVISION = MathContext.DECIMAL128;
    private static final EnumSet<BookingType> TRADES = EnumSet.of(BookingType.BUY, BookingType.SELL);
    private static final Comparator<Entry> CHRONOLOGICAL = Comparator.comparing(Entry::date)
            .thenComparing(entry -> !entry.openingSplit())
            .thenComparing(Entry::timestamp, Comparator.nullsLast(OffsetDateTime.timeLineOrder()))
            .thenComparingLong(Entry::sequence);

    record Instrument(String id, String symbol, String name, String kind) {}

    record Entry(
            UUID id, long sequence, LocalDate date, OffsetDateTime timestamp, BookingType type,
            BigDecimal amount, BigDecimal fee, BigDecimal quantity, BigDecimal unitPrice, String source,
            Instrument instrument, boolean openingSplit) {
        Entry(UUID id, long sequence, LocalDate date, OffsetDateTime timestamp, BookingType type,
              BigDecimal amount, BigDecimal fee, BigDecimal quantity, BigDecimal unitPrice, String source,
              Instrument instrument) {
            this(id, sequence, date, timestamp, type, amount, fee, quantity, unitPrice, source, instrument, false);
        }
    }

    private record Lot(LocalDate date, BigDecimal quantity, BigDecimal cost) {}

    private static final class Holding {
        private final Instrument instrument;
        private final ArrayDeque<Lot> lots = new ArrayDeque<>();
        private final List<SplitAdjustment> splits = new ArrayList<>();
        private final Map<UUID, BigDecimal> dividendQuantities = new LinkedHashMap<>();
        private final Booked booked = new Booked();
        private BigDecimal quantity = ZERO;
        private BigDecimal tradeFees = ZERO;
        private BigDecimal buyCosts = ZERO;
        private BigDecimal soldProceeds = ZERO;
        private Valuation tradeMark;
        private Valuation marketMark;
        private boolean basisUncertain;

        private Holding(Instrument instrument, Valuation marketMark) {
            this.instrument = instrument;
            this.marketMark = marketMark;
        }

        private BigDecimal cost() {
            return lots.stream().map(Lot::cost).reduce(ZERO, BigDecimal::add);
        }

        private Valuation mark() {
            if (marketMark == null || (tradeMark != null && marketMark.date().isBefore(tradeMark.date()))) {
                return tradeMark;
            }
            return marketMark;
        }
    }

    private static final class Booked {
        private BigDecimal deposits = ZERO;
        private BigDecimal withdrawals = ZERO;
        private BigDecimal cash = ZERO;
        private BigDecimal realized = ZERO;
        private BigDecimal dividends = ZERO;
        private BigDecimal interest = ZERO;
        private BigDecimal taxPaid = ZERO;
        private BigDecimal taxRefunded = ZERO;
        private BigDecimal fees = ZERO;
        private int trades;
        private int count;

        private void record(Entry entry, BigDecimal realizedProfit) {
            // Computed catalog events have no journal id or cash movement.
            if (entry.id() == null) return;
            count++;
            fees = fees.add(entry.fee());
            cash = cash.add(cashMovement(entry));
            realized = realized.add(realizedProfit);
            if (TRADES.contains(entry.type())) trades++;

            switch (entry.type()) {
                case DEPOSIT -> deposits = deposits.add(entry.amount());
                case WITHDRAWAL -> withdrawals = withdrawals.add(entry.amount());
                case DIVIDEND -> dividends = dividends.add(entry.amount());
                case INTEREST -> interest = interest.add(entry.amount());
                case FEE -> fees = fees.add(entry.amount());
                case TAX -> taxPaid = taxPaid.add(entry.amount());
                case TAX_REFUND -> taxRefunded = taxRefunded.add(entry.amount());
                default -> { }
            }
        }

        private Totals totals() {
            return new Totals(deposits, withdrawals, deposits.subtract(withdrawals), cash, realized,
                    dividends, interest, taxPaid, taxRefunded, fees, trades, count);
        }
    }

    static final class Book {
        private final Map<String, Holding> holdings = new LinkedHashMap<>();
        private final List<Warning> warnings = new ArrayList<>();
        private final Map<String, Valuation> prices;

        Book(Map<String, Valuation> prices) {
            this.prices = new HashMap<>(prices);
        }

        RealizedTrade apply(Entry entry) {
            if (entry.instrument() == null) return null;
            String instrumentId = entry.instrument().id();
            var holding = holdings.computeIfAbsent(instrumentId, id -> new Holding(entry.instrument(), prices.get(id)));
            if (TRADES.contains(entry.type())) {
                holding.tradeMark = new Valuation(entry.unitPrice(), entry.date(), "TRADE", entry.source(), false);
                holding.tradeFees = holding.tradeFees.add(entry.fee());
            }

            RealizedTrade realization = switch (entry.type()) {
                case BUY -> {
                    buy(holding, entry);
                    yield null;
                }
                case SELL -> sell(holding, entry);
                case SPLIT -> {
                    split(holding, entry);
                    yield null;
                }
                default -> null;
            };
            holding.booked.record(entry, realization == null ? ZERO : realization.profit());
            return realization;
        }

        private void buy(Holding holding, Entry entry) {
            BigDecimal cost = entry.amount().add(entry.fee());
            holding.buyCosts = holding.buyCosts.add(cost);
            holding.lots.addLast(new Lot(entry.date(), entry.quantity(), cost));
            holding.quantity = holding.quantity.add(entry.quantity());
        }

        private RealizedTrade sell(Holding holding, Entry entry) {
            BigDecimal saleProceeds = entry.amount().subtract(entry.fee());
            holding.soldProceeds = holding.soldProceeds.add(saleProceeds);
            // An unmatched sale leaves the opening balance unknown. Later buys are new lots.
            // Without the opening balance, later sales cannot be allocated to those lots with certainty.
            BigDecimal matched = holding.basisUncertain ? ZERO : entry.quantity().min(holding.quantity);
            BigDecimal unmatched = entry.quantity().subtract(matched);
            if (unmatched.signum() > 0) {
                warnings.add(new Warning("UNMATCHED_SALE", entry.id(), holding.instrument.id(), entry.date(), unmatched));
                if (holding.basisUncertain) holding.quantity = holding.quantity.subtract(unmatched).max(ZERO);
                holding.basisUncertain = true;
            }
            if (matched.signum() == 0) return null;

            BigDecimal remaining = matched;
            BigDecimal cost = ZERO;
            while (remaining.signum() > 0) {
                Lot lot = holding.lots.removeFirst();
                BigDecimal closed = remaining.min(lot.quantity());
                BigDecimal allocated = prorate(lot.cost(), closed, lot.quantity());
                cost = cost.add(allocated);
                remaining = remaining.subtract(closed);
                if (closed.compareTo(lot.quantity()) < 0) {
                    holding.lots.addFirst(new Lot(lot.date(), lot.quantity().subtract(closed), lot.cost().subtract(allocated)));
                }
            }
            holding.quantity = holding.quantity.subtract(matched);
            BigDecimal proceeds = prorate(saleProceeds, matched, entry.quantity());
            return new RealizedTrade(entry.id(), holding.instrument.id(), entry.date(), matched, proceeds, cost, proceeds.subtract(cost));
        }

        private void split(Holding holding, Entry entry) {
            BigDecimal current = holding.quantity;
            // An uncertain opening balance or a non-representable fractional
            // entitlement needs the broker's actual quantity before valuation.
            if (entry.quantity() == null) {
                invalidateSplit(holding, entry);
                return;
            }
            BigDecimal after = current.add(entry.quantity());
            if (current.signum() <= 0 || after.signum() <= 0 || holding.basisUncertain) {
                holding.quantity = after.min(current).max(ZERO);
                invalidateSplit(holding, entry);
                return;
            }

            var adjusted = new ArrayDeque<Lot>();
            BigDecimal remaining = after;
            int lotsLeft = holding.lots.size();
            for (Lot lot : holding.lots) {
                BigDecimal quantity = --lotsLeft == 0 ? remaining : prorate(after, lot.quantity(), current);
                if (quantity.signum() <= 0) {
                    holding.quantity = after;
                    invalidateSplit(holding, entry);
                    return;
                }
                adjusted.addLast(new Lot(lot.date(), quantity, lot.cost()));
                remaining = remaining.subtract(quantity);
            }
            holding.splits.add(new SplitAdjustment(entry.date(), current, after, entry.openingSplit(), entry.id()));
            holding.lots.clear();
            holding.lots.addAll(adjusted);
            holding.quantity = after;
            holding.tradeMark = adjust(holding.tradeMark, current, after);
            if (olderThanSplit(holding.marketMark, entry.date())) {
                holding.marketMark = adjust(holding.marketMark, current, after);
            }
        }

        private void invalidateSplit(Holding holding, Entry entry) {
            holding.basisUncertain = true;
            warnings.add(new Warning("UNMATCHED_SPLIT", entry.id(), holding.instrument.id(), entry.date(), entry.quantity()));
        }

        private static boolean olderThanSplit(Valuation mark, LocalDate splitDate) {
            return mark != null && mark.date().isBefore(splitDate);
        }

        private static Valuation adjust(Valuation mark, BigDecimal before, BigDecimal after) {
            if (mark == null) return null;
            return new Valuation(mark.price().multiply(before).divide(after, DIVISION),
                    mark.date(), mark.kind(), mark.source(), true, mark.fx());
        }

        private Position position(Holding holding, LocalDate asOf) {
            if (holding.quantity.signum() == 0) return null;

            var instrument = holding.instrument;
            BigDecimal quantity = holding.quantity;
            Valuation last = holding.mark();
            if (last == null || holding.basisUncertain) {
                warnings.add(new Warning(holding.basisUncertain ? "UNRESOLVED_POSITION" : "UNPRICED_POSITION", null, instrument.id(), asOf, quantity));
                return new Position(instrument.id(), instrument.symbol(), instrument.name(), instrument.kind(), quantity,
                        holding.basisUncertain ? null : holding.cost(), null, holding.booked.realized, null,
                        !holding.basisUncertain, null);
            }

            if (usesStalePrice(last, asOf)) {
                warnings.add(new Warning(STALE_MARKET_PRICE, null, instrument.id(), asOf, quantity));
            }
            if (usesStaleFx(last)) {
                warnings.add(new Warning(STALE_FX_RATE, null, instrument.id(), asOf, quantity));
            }
            BigDecimal value = last.price().multiply(holding.quantity);
            BigDecimal cost = holding.cost();
            return new Position(instrument.id(), instrument.symbol(), instrument.name(), instrument.kind(), quantity,
                    cost, value, holding.booked.realized, value.subtract(cost), true, last);
        }

        void observe(PortfolioHistory.Quote quote) {
            prices.put(quote.instrumentId(), quote.valuation());
            Holding holding = holdings.get(quote.instrumentId());
            if (holding != null) holding.marketMark = quote.valuation();
        }

        private static boolean usesStalePrice(Valuation mark, LocalDate day) {
            return mark.date().isBefore(day.minusDays(WARNING_AFTER_DAYS));
        }

        private static boolean usesStaleFx(Valuation mark) {
            return mark.fx() != null && mark.fx().rateDate().isBefore(mark.date().minusDays(WARNING_AFTER_DAYS));
        }

        BigDecimal marketValue(LocalDate date, Map<String, Warning> priceWarnings) {
            BigDecimal value = ZERO;
            boolean complete = true;
            for (Holding holding : holdings.values()) {
                if (holding.basisUncertain) {
                    complete = false;
                    continue;
                }
                if (holding.quantity.signum() == 0) continue;
                Valuation mark = holding.marketMark;
                String id = holding.instrument.id();
                if (mark == null) {
                    complete = false;
                    priceWarnings.computeIfAbsent("MISSING_MARKET_PRICE:" + id,
                            key -> new Warning("MISSING_MARKET_PRICE", null, id, date, holding.quantity));
                    continue;
                }
                if (usesStalePrice(mark, date)) {
                    priceWarnings.computeIfAbsent(STALE_MARKET_PRICE + ':' + id,
                            key -> new Warning(STALE_MARKET_PRICE, null, id, date, holding.quantity));
                }
                if (usesStaleFx(mark)) {
                    priceWarnings.computeIfAbsent(STALE_FX_RATE + ':' + id,
                            key -> new Warning(STALE_FX_RATE, null, id, date, holding.quantity));
                }
                value = value.add(mark.price().multiply(holding.quantity));
            }
            return complete ? value : null;
        }

        List<Warning> warnings() {
            return List.copyOf(warnings);
        }
    }

    private static BigDecimal prorate(BigDecimal total, BigDecimal part, BigDecimal whole) {
        return part.compareTo(whole) == 0 ? total : total.multiply(part).divide(whole, DIVISION);
    }

    static BigDecimal cashMovement(Entry entry) {
        return switch (entry.type()) {
            case DEPOSIT, SELL, DIVIDEND, INTEREST, TAX_REFUND -> entry.amount().subtract(entry.fee());
            case BUY, WITHDRAWAL, FEE, TAX -> entry.amount().add(entry.fee()).negate();
            case SPLIT -> ZERO;
        };
    }

    static BigDecimal externalFlow(Entry entry) {
        return switch (entry.type()) {
            case DEPOSIT -> entry.amount();
            case WITHDRAWAL -> entry.amount().negate();
            default -> ZERO;
        };
    }

    static Summary summarize(String portfolioId, String currency, LocalDate asOf, List<Entry> entries,
                             Map<String, Valuation> marketPrices) {
        var book = new Book(marketPrices);
        var booked = new Booked();
        var realizedTrades = new ArrayList<RealizedTrade>();
        for (Entry entry : through(entries, asOf)) {
            var realized = book.apply(entry);
            if (entry.type() == BookingType.DIVIDEND && entry.instrument() != null) {
                var holding = book.holdings.get(entry.instrument().id());
                // A closed position is known to be zero. A missing purchase history is unknown.
                if (!holding.basisUncertain && holding.buyCosts.signum() > 0) {
                    holding.dividendQuantities.put(entry.id(), holding.quantity);
                }
            }
            if (realized != null) realizedTrades.add(realized);
            booked.record(entry, realized == null ? ZERO : realized.profit());
        }

        var positions = new ArrayList<Position>();
        var assets = new ArrayList<AssetResult>();
        for (Holding holding : book.holdings.values().stream().sorted(Comparator.comparing(holding -> holding.instrument.id())).toList()) {
            Position position = book.position(holding, asOf);
            if (position != null) positions.add(position);
            assets.add(assetResult(holding, position));
        }
        boolean valuationComplete = assets.stream().allMatch(AssetResult::basisComplete)
                && positions.stream().allMatch(position -> position.marketValue() != null);
        BigDecimal market = valuationComplete ? positions.stream().map(Position::marketValue).reduce(ZERO, BigDecimal::add) : null;
        BigDecimal unrealized = valuationComplete ? positions.stream().map(Position::unrealizedProfit).reduce(ZERO, BigDecimal::add) : null;
        Totals totals = booked.totals();
        return new Summary(portfolioId, currency, asOf, totals.netCashChange(), market,
                market == null ? null : market.add(totals.netCashChange()), totals.netContributions(),
                totals.realizedProfit(), unrealized, totals.dividends(), totals.interest(), totals.taxPaid(),
                totals.taxRefunded(), totals.fees(), valuationComplete,
                assets.stream().allMatch(AssetResult::basisComplete), List.copyOf(positions), List.copyOf(assets),
                List.copyOf(realizedTrades), book.warnings());
    }

    private static AssetResult assetResult(Holding holding, Position position) {
        var booked = holding.booked;
        boolean basisComplete = !holding.basisUncertain;
        BigDecimal otherFees = booked.fees.subtract(holding.tradeFees);
        BigDecimal unrealized = basisComplete ? (position == null ? ZERO : position.unrealizedProfit()) : null;
        BigDecimal profit = unrealized == null ? null : booked.realized.add(unrealized).add(booked.dividends)
                .add(booked.interest).subtract(booked.taxPaid).add(booked.taxRefunded).subtract(otherFees);
        Valuation valuation = position == null ? null : position.valuation();
        List<OpenLot> lots = basisComplete ? holding.lots.stream()
                .map(lot -> openLot(lot, valuation))
                .toList() : List.of();
        return new AssetResult(holding.instrument.id(), holding.quantity, booked.realized, unrealized, booked.dividends,
                booked.interest, booked.taxPaid, booked.taxRefunded, otherFees, holding.tradeFees, holding.buyCosts,
                holding.soldProceeds, profit, basisComplete, lots, List.copyOf(holding.splits),
                Map.copyOf(holding.dividendQuantities));
    }

    private static OpenLot openLot(Lot lot, Valuation valuation) {
        BigDecimal unitCost = lot.cost().divide(lot.quantity(), DIVISION);
        BigDecimal profit = valuation == null ? null : valuation.price().multiply(lot.quantity()).subtract(lot.cost());
        BigDecimal returnPct = profit == null || lot.cost().signum() == 0 ? null
                : profit.movePointRight(2).divide(lot.cost(), DIVISION);
        return new OpenLot(lot.date(), lot.quantity(), unitCost, profit, returnPct);
    }

    static AnnualReport report(String portfolioId, String currency, int year, LocalDate end, List<Entry> entries) {
        var book = new Book(Map.of());
        var booked = new Booked();
        var months = new LinkedHashMap<Integer, Booked>();
        var realized = new ArrayList<RealizedTrade>();
        BigDecimal opening = ZERO;

        for (Entry entry : through(entries, end)) {
            var match = book.apply(entry);
            if (entry.date().getYear() < year) {
                opening = opening.add(cashMovement(entry));
                continue;
            }

            if (match != null) realized.add(match);
            BigDecimal profit = match == null ? ZERO : match.profit();
            booked.record(entry, profit);
            months.computeIfAbsent(entry.date().getMonthValue(), _ -> new Booked()).record(entry, profit);
        }

        var monthly = new ArrayList<Month>();
        for (int month = 1; month <= end.getMonthValue(); month++) {
            Booked activity = months.get(month);
            monthly.add(new Month(month, activity == null ? new Booked().totals() : activity.totals()));
        }
        Totals totals = booked.totals();
        var annualWarnings = book.warnings.stream().filter(warning -> warning.date().getYear() == year).toList();
        return new AnnualReport(portfolioId, currency, year, end, end.equals(LocalDate.of(year, 12, 31)),
                opening, opening.add(totals.netCashChange()), totals, annualWarnings.stream().noneMatch(PortfolioEngine::basisWarning),
                List.copyOf(monthly), List.copyOf(realized), annualWarnings);
    }

    private static boolean basisWarning(Warning warning) {
        return warning.code().equals("UNMATCHED_SALE") || warning.code().equals("UNMATCHED_SPLIT");
    }

    static List<Entry> through(List<Entry> entries, LocalDate end) {
        return entries.stream().filter(entry -> !entry.date().isAfter(end)).sorted(CHRONOLOGICAL).toList();
    }
}
