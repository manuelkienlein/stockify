package de.stockify.synchronization;

import com.fasterxml.jackson.databind.JsonNode;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static de.stockify.marketdata.MarketModels.FiscalPeriod;
import static de.stockify.marketdata.MarketModels.FiscalPeriod.*;
import static de.stockify.marketdata.MarketModels.FundamentalsInput;

final class SecEdgarReports {
    private static final Set<String> ANNUAL_FORMS = Set.of("10-K", "20-F", "40-F");
    private static final List<FiscalPeriod> QUARTERS = List.of(Q1, Q2, Q3, Q4);

    private SecEdgarReports() {}

    static List<FundamentalsInput> parse(JsonNode recent, JsonNode facts, LocalDate today) {
        LocalDate earliest = today.minusYears(5);
        var filings = filings(recent, earliest.minusYears(1), today);
        Map<FiscalKey, Report> reports = new HashMap<>();
        for (Metric metric : Metric.values()) {
            for (String taxonomy : List.of("us-gaap", "ifrs-full")) {
                for (String tag : metric.tags) {
                    var units = facts.path(taxonomy).path(tag).path("units");
                    for (var unit : units.properties()) {
                        String currency = metric.currency(unit.getKey());
                        if (currency == null) continue;
                        for (JsonNode observation : unit.getValue()) {
                            addFact(reports, filings, observation, metric, taxonomy + ':' + tag, currency);
                        }
                    }
                }
            }
        }
        List<FundamentalsInput> result = new ArrayList<>();
        for (var entry : reports.entrySet()) {
            FiscalKey key = entry.getKey();
            Report report = entry.getValue();
            if (report.end.isBefore(earliest)) continue;
            if (key.period == FY) {
                addRows(result, key, report, null);
                Report thirdQuarter = reports.get(new FiscalKey(key.year, Q3));
                addRows(result, new FiscalKey(key.year, Q4), report, thirdQuarter);
            } else {
                int index = QUARTERS.indexOf(key.period);
                Report previous = index == 0 ? null : reports.get(new FiscalKey(key.year, QUARTERS.get(index - 1)));
                addRows(result, key, report, previous);
            }
        }
        return result.stream().sorted(Comparator.comparing(FundamentalsInput::periodEnd).reversed()
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency)).toList();
    }

    private static Map<String, Filing> filings(JsonNode recent, LocalDate from, LocalDate today) {
        Map<String, Filing> filings = new HashMap<>();
        for (int i = 0; i < recent.path("accessionNumber").size(); i++) {
            String form = recent.path("form").path(i).asText().replaceFirst("/A$", "");
            if (!ANNUAL_FORMS.contains(form) && !form.equals("10-Q")) continue;
            LocalDate end = date(recent.path("reportDate").path(i));
            LocalDate filed = date(recent.path("filingDate").path(i));
            if (end == null || filed == null || end.isBefore(from) || filed.isBefore(end) || filed.isAfter(today)) continue;
            filings.put(recent.path("accessionNumber").path(i).asText(), new Filing(end, filed, ANNUAL_FORMS.contains(form)));
        }
        return filings;
    }

    private static void addFact(Map<FiscalKey, Report> reports, Map<String, Filing> filings, JsonNode row,
                                Metric metric, String concept, String currency) {
        Filing filing = filings.get(row.path("accn").asText());
        JsonNode value = row.path("val");
        if (filing == null || !value.isNumber() || !filing.end.equals(date(row.path("end")))) return;
        int year = row.path("fy").asInt();
        String period = row.path("fp").asText();
        if (Math.abs(year - filing.end.getYear()) > 1 || !(filing.annual ? period.equals("FY") : period.matches("Q[123]"))) return;
        LocalDate start = date(row.path("start"));
        if (metric.instant ? start != null : start == null || start.isAfter(filing.end)) return;
        BigDecimal amount = value.decimalValue();
        if ((metric == Metric.REVENUE || metric == Metric.ASSETS || metric == Metric.DIVIDEND || metric == Metric.CAPEX)
                && amount.signum() < 0) return;
        try {
            MarketValidation.numericPrecision(amount, metric.name());
        } catch (ApiProblem exception) {
            return;
        }
        var key = new FiscalKey(year, FiscalPeriod.valueOf(period));
        var report = reports.compute(key, (_, existing) -> existing == null || filing.end.isAfter(existing.end)
                ? new Report(filing.end) : existing);
        if (!report.end.equals(filing.end)) return;
        var context = new Context(metric, concept, currency, start);
        report.facts.merge(context, new Observation(amount, filing.filed, row.path("accn").asText()), (old, next) ->
                next.filed.isBefore(old.filed) ? old : next);
    }

    private static void addRows(List<FundamentalsInput> result, FiscalKey key, Report report, Report previous) {
        Set<String> currencies = report.facts.keySet().stream().map(Context::currency)
                .filter(currency -> !currency.equals("shares")).collect(Collectors.toSet());
        for (String currency : currencies) {
            var revenue = report.value(Metric.REVENUE, currency, key.period, previous);
            var operatingIncome = report.value(Metric.OPERATING_INCOME, currency, key.period, previous);
            var netIncome = report.value(Metric.NET_INCOME, currency, key.period, previous);
            var eps = report.value(Metric.EPS, currency, key.period, previous);
            var dividend = report.value(Metric.DIVIDEND, currency, key.period, previous);
            var cash = report.value(Metric.OPERATING_CASH_FLOW, currency, key.period, previous);
            var capex = report.value(Metric.CAPEX, currency, key.period, previous);
            Reading fcf = cash != null && capex != null && cash.start.equals(capex.start)
                    ? new Reading(cash.amount.subtract(capex.amount), cash.start, later(cash.filed, capex.filed), combine(cash, capex)) : null;
            var assets = report.value(Metric.ASSETS, currency, key.period, previous);
            var book = report.bookValuePerShare(currency, key.period);
            if (key.period == Q4 && revenue == null && operatingIncome == null && netIncome == null
                    && eps == null && dividend == null && fcf == null) continue;
            LocalDate filed = null;
            var starts = new java.util.HashSet<LocalDate>();
            var filings = new java.util.TreeSet<String>();
            for (var reading : new Reading[]{revenue, operatingIncome, netIncome, eps, assets, fcf, dividend, book}) {
                if (reading == null) continue;
                filed = filed == null ? reading.filed : later(filed, reading.filed);
                if (reading.start != null) starts.add(reading.start);
                filings.addAll(reading.accessions);
            }
            if (filed != null) result.add(new FundamentalsInput(report.end, key.year, key.period, currency,
                    amount(revenue), amount(operatingIncome), amount(netIncome), amount(eps), null, amount(assets),
                    amount(fcf), filed, amount(book), amount(dividend), null, null, null, null, null, null,
                    String.join(",", filings), starts.size() == 1 ? starts.iterator().next() : null));
        }
    }

    private static Set<String> combine(Reading first, Reading second) {
        var documents = new java.util.HashSet<>(first.accessions);
        documents.addAll(second.accessions);
        return documents;
    }

    private static BigDecimal amount(Reading reading) {
        return reading == null ? null : reading.amount;
    }

    private static LocalDate later(LocalDate first, LocalDate second) {
        return first.isAfter(second) ? first : second;
    }

    private static LocalDate date(JsonNode node) {
        if (!node.isTextual()) return null;
        try {
            return LocalDate.parse(node.asText());
        } catch (DateTimeParseException exception) {
            return null;
        }
    }

    private static boolean spans(LocalDate start, LocalDate end, int quarters) {
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        return days >= 75L * quarters && days <= 105L * quarters;
    }

    private static final class Report {
        final LocalDate end;
        final Map<Context, Observation> facts = new HashMap<>();

        Report(LocalDate end) {
            this.end = end;
        }

        Reading bookValuePerShare(String currency, FiscalPeriod period) {
            var equity = value(Metric.PARENT_EQUITY, currency, period, null);
            var shares = value(Metric.COMMON_SHARES, "shares", period, null);
            if (equity == null || shares == null || shares.amount.signum() <= 0) return null;
            // Company Facts may include preferred stock without a separately reported common-equity amount.
            if (facts.entrySet().stream().anyMatch(entry -> (entry.getKey().metric == Metric.PREFERRED_SHARES
                    || entry.getKey().metric == Metric.PREFERRED_VALUE) && entry.getValue().amount.signum() > 0)) return null;
            return new Reading(equity.amount.divide(shares.amount, 8, RoundingMode.HALF_UP), null,
                    later(equity.filed, shares.filed), combine(equity, shares));
        }

        Reading value(Metric metric, String currency, FiscalPeriod period, Report previous) {
            var matching = facts.entrySet().stream()
                    .filter(entry -> entry.getKey().metric == metric && entry.getKey().currency.equals(currency))
                    .sorted(Comparator.<Map.Entry<Context, Observation>>comparingInt(entry -> metric.preference(entry.getKey().concept))
                            .thenComparing(entry -> entry.getKey().concept)
                            .thenComparing(entry -> entry.getKey().start, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .toList();
            int quarters = period == FY ? 4 : 1;
            for (var entry : matching) {
                if (metric.instant || spans(entry.getKey().start, end, quarters)) {
                    return new Reading(entry.getValue().amount, entry.getKey().start, entry.getValue().filed, Set.of(entry.getValue().accession));
                }
            }
            if (previous == null || !metric.additive || !spans(previous.end.plusDays(1), end, 1)) return null;
            for (var entry : matching) {
                int quarter = QUARTERS.indexOf(period) + 1;
                Context context = entry.getKey();
                var earlier = previous.facts.get(context);
                if (earlier != null && spans(context.start, end, quarter) && spans(context.start, previous.end, quarter - 1)) {
                    BigDecimal difference = entry.getValue().amount.subtract(earlier.amount);
                    if ((metric == Metric.REVENUE || metric == Metric.CAPEX) && difference.signum() < 0) continue;
                    return new Reading(difference, previous.end.plusDays(1), later(entry.getValue().filed, earlier.filed),
                            Set.copyOf(List.of(entry.getValue().accession, earlier.accession)));
                }
            }
            return null;
        }
    }

    private enum Metric {
        REVENUE(true, "RevenueFromContractWithCustomerExcludingAssessedTax", "Revenues", "SalesRevenueNet", "Revenue"),
        OPERATING_INCOME(true, "OperatingIncomeLoss", "ProfitLossFromOperatingActivities"),
        NET_INCOME(true, "NetIncomeLoss", "ProfitLossAttributableToOwnersOfParent", "ProfitLoss"),
        ASSETS(false, true, "Assets"),
        PARENT_EQUITY(false, true, "StockholdersEquity", "EquityAttributableToOwnersOfParent"),
        COMMON_SHARES(false, true, "CommonStockSharesOutstanding"),
        PREFERRED_SHARES(false, true, "PreferredStockSharesOutstanding"),
        PREFERRED_VALUE(false, true, "PreferredStockValue"),
        EPS(false, "EarningsPerShareDiluted", "DilutedEarningsLossPerShare", "EarningsPerShareBasic", "BasicEarningsLossPerShare"),
        DIVIDEND(false, "CommonStockDividendsPerShareDeclared", "DividendsRecognisedAsDistributionsToOwnersPerShare"),
        OPERATING_CASH_FLOW(true, "NetCashProvidedByUsedInOperatingActivities", "CashFlowsFromUsedInOperatingActivities"),
        CAPEX(true, "PaymentsToAcquirePropertyPlantAndEquipment", "PurchaseOfPropertyPlantAndEquipmentClassifiedAsInvestingActivities");

        final boolean additive;
        final boolean instant;
        final List<String> tags;

        Metric(boolean additive, String... tags) {
            this(additive, false, tags);
        }

        Metric(boolean additive, boolean instant, String... tags) {
            this.additive = additive;
            this.instant = instant;
            this.tags = List.of(tags);
        }

        String currency(String unit) {
            if (this == COMMON_SHARES || this == PREFERRED_SHARES) return unit.equals("shares") ? unit : null;
            if (this == EPS || this == DIVIDEND) {
                return unit.matches("[A-Z]{3}/shares") ? unit.substring(0, 3) : null;
            }
            return unit.matches("[A-Z]{3}") ? unit : null;
        }

        int preference(String concept) {
            return tags.indexOf(concept.substring(concept.indexOf(':') + 1));
        }
    }

    private record Filing(LocalDate end, LocalDate filed, boolean annual) {}
    private record FiscalKey(int year, FiscalPeriod period) {}
    private record Context(Metric metric, String concept, String currency, LocalDate start) {}
    private record Observation(BigDecimal amount, LocalDate filed, String accession) {}
    private record Reading(BigDecimal amount, LocalDate start, LocalDate filed, Set<String> accessions) {}
}
