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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static de.stockify.marketdata.MarketModels.*;

/** Select exactly one source series. A MANUAL row never becomes a provider observation. */
final class MarketDataReader {
    private MarketDataReader() {}

    record Quotes(PriceBatchInput batch, Map<LocalDate, Instant> revisions) {}
    private record Series(String source, String currency, long listingId) {}

    static Optional<Quotes> prices(MarketDataClient client, String isin, FeedMapping mapping, LocalDate from, LocalDate to) {
        var revisions = new HashMap<LocalDate, Instant>();
        var prices = new ArrayList<PriceInput>();
        var series = new HashSet<Series>();
        try {
            client.rows("prices", isin, "&from=" + from + "&to=" + to, row -> {
                String source = row.path("source").asText();
                if (!source.startsWith("EODHD.") || (mapping != null && !mapping.source().equals(source))) return;
                String currency = row.path("currency").asText();
                if (mapping != null && !mapping.currency().equals(currency)) throw MarketDataClient.invalid();
                // An imported instrument may have no direct EODHD mapping. Never mix listings.
                var listing = row.path("listingId");
                if (!listing.isIntegralNumber() || !listing.canConvertToLong() || listing.longValue() <= 0) {
                    throw MarketDataClient.invalid();
                }
                series.add(new Series(source, currency, listing.longValue()));
                if (series.size() > 1) {
                    throw new ProviderError("MARKET_DATA_AMBIGUOUS",
                            "Mehrere Kursreihen gefunden. Bitte den gesamten Katalog synchronisieren.");
                }
                LocalDate date = LocalDate.parse(row.path("date").asText());
                if (date.isBefore(from) || date.isAfter(to)
                        || revisions.put(date, Instant.parse(row.path("updatedAt").asText())) != null) {
                    throw MarketDataClient.invalid();
                }
                prices.add(new PriceInput(date, amount(row,"open"), amount(row,"high"), amount(row,"low"),
                        amount(row,"close"), amount(row,"volume"), null, amount(row,"adjustedClose")));
            });
            if (prices.isEmpty()) return Optional.empty();
            var selected = series.iterator().next();
            var feed = FeedMapping.of(selected.source().substring("EODHD.".length()), selected.currency(), false);
            if (!selected.source().equals(feed.source()) || !selected.currency().equals(feed.currency())) throw MarketDataClient.invalid();
            var batch = new PriceBatchInput(feed.source(), feed.currency(), List.copyOf(prices));
            MarketValidation.priceBatch(batch);
            return Optional.of(new Quotes(batch, Map.copyOf(revisions)));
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
