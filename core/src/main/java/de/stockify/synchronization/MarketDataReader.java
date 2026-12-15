package de.stockify.synchronization;

import com.fasterxml.jackson.databind.JsonNode;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static de.stockify.marketdata.MarketModels.*;

/** Select exactly one source series. A MANUAL row never becomes a provider observation. */
final class MarketDataReader {
    private MarketDataReader() {}

    record Quotes(List<PriceInput> prices, Map<LocalDate, Instant> revisions) {}

    static Quotes prices(MarketDataClient client, String isin, FeedMapping mapping, LocalDate from, LocalDate to) {
        var revisions = new HashMap<LocalDate, Instant>();
        var prices = new ArrayList<PriceInput>();
        try {
            client.rows("prices", isin, "&from=" + from + "&to=" + to, row -> {
                if (!mapping.source().equals(row.path("source").asText())) return;
                LocalDate date = LocalDate.parse(row.path("date").asText());
                if (date.isBefore(from) || date.isAfter(to) || !mapping.currency().equals(row.path("currency").asText())
                        || revisions.put(date, Instant.parse(row.path("updatedAt").asText())) != null) {
                    throw MarketDataClient.invalid();
                }
                prices.add(new PriceInput(date, amount(row,"open"), amount(row,"high"), amount(row,"low"),
                        amount(row,"close"), amount(row,"volume"), null, amount(row,"adjustedClose")));
            });
            if (!prices.isEmpty()) MarketValidation.priceBatch(new PriceBatchInput(mapping.source(), mapping.currency(), prices));
            return new Quotes(List.copyOf(prices), Map.copyOf(revisions));
        } catch (ApiProblem | java.time.DateTimeException | IllegalArgumentException e) {
            throw MarketDataClient.invalid();
        }
    }

    static ReportProvider.Download reports(MarketDataClient client, Profile profile, ProviderId provider, String cik, LocalDate through) {
        var instrument = profile.instrument();
        String expected = null;
        if (provider == ProviderId.SEC) {
            expected = cik == null || cik.isBlank() ? profile.secCik() : SecIdentifier.cik(cik);
            if (profile.secCik() != null && !profile.secCik().equals(expected)) {
                throw ApiProblem.conflict("Die SEC-CIK passt nicht zum gespeicherten Unternehmen.");
            }
        } else {
            expected = profile.providerSymbol();
        }
        String source = expected == null ? null : provider.name() + "." + expected;
        Map<String, List<FundamentalsInput>> series = new HashMap<>();
        try {
            client.rows("reports", instrument.isin(), "&to=" + through, row -> {
                String actual = row.path("source").asText();
                if (!actual.startsWith(provider.name() + ".") || source != null && !actual.equals(source)) return;
                if (!actual.matches("SEC\\.[0-9]{10}|EODHD\\.[A-Z0-9._-]+")) throw MarketDataClient.invalid();
                var end = LocalDate.parse(row.path("periodEnd").asText());
                var periods = series.computeIfAbsent(actual, _ -> new ArrayList<>());
                if (end.isAfter(through) || periods.size() >= 1000 || series.size() > 1) throw MarketDataClient.invalid();
                periods.add(new FundamentalsInput(end, row.path("fiscalYear").asInt(),
                        FiscalPeriod.valueOf(row.path("fiscalPeriod").asText()), row.path("currency").asText(),
                        amount(row,"revenue"), amount(row,"operatingIncome"), amount(row,"netIncome"), amount(row,"eps"),
                        null, amount(row,"totalAssets"), amount(row,"freeCashFlow"), date(row,"publishedOn"),
                        null, null, null, null, null, null, null, null, null, date(row,"periodStart")));
            });
        } catch (java.time.DateTimeException | IllegalArgumentException e) {
            throw MarketDataClient.invalid();
        }
        var issuer = profile.issuer() == null ? instrument.name() : profile.issuer();
        if (series.isEmpty()) return new ReportProvider.Download(source, issuer, List.of());
        var result = series.entrySet().iterator().next();
        return new ReportProvider.Download(result.getKey(), issuer, List.copyOf(result.getValue()));
    }

    private static BigDecimal amount(JsonNode row, String name) {
        if (!row.hasNonNull(name)) return null;
        String raw = row.get(name).textValue();
        if (raw == null || !raw.matches("-?\\d{1,20}(\\.\\d{1,18})?")) throw MarketDataClient.invalid();
        return new BigDecimal(raw);
    }

    private static LocalDate date(JsonNode row, String name) {
        return row.hasNonNull(name) ? LocalDate.parse(row.get(name).asText()) : null;
    }
}
