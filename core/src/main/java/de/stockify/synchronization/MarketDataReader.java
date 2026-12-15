package de.stockify.synchronization;

import com.fasterxml.jackson.databind.JsonNode;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketEventsService.ActionInput;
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

    static Optional<Quotes> prices(MarketDataClient client, MarketDataClient.Key key, FeedMapping mapping, LocalDate from, LocalDate to) {
        var matches = new HashMap<Series, List<JsonNode>>();
        var alternatives = new HashMap<Series, List<JsonNode>>();
        try {
            client.rows("prices", key, "&from=" + from + "&to=" + to, row -> {
                String source = row.path("source").asText();
                if (!source.startsWith("EODHD.")) return;
                boolean matchesSource = mapping == null || mapping.source().equals(source);
                if (!matchesSource && key.assetCode() == null) return;
                String currency = row.path("currency").asText();
                if (matchesSource && mapping != null && !mapping.currency().equals(currency)) throw MarketDataClient.invalid();
                var listing = row.path("listingId");
                if (!listing.isIntegralNumber() || !listing.canConvertToLong() || listing.longValue() <= 0) {
                    throw MarketDataClient.invalid();
                }
                var candidates = matchesSource ? matches : alternatives;
                var series = new Series(source, currency, listing.longValue());
                candidates.computeIfAbsent(series, _ -> new ArrayList<>()).add(row);
            });

            // A coin may be quoted in another currency by the service. Decide once across all
            // pages so a later exact match wins and no series ever borrows another's prices.
            var candidates = matches.isEmpty() ? alternatives : matches;
            if (candidates.isEmpty()) return Optional.empty();
            if (candidates.size() > 1) {
                throw new ProviderError("MARKET_DATA_AMBIGUOUS",
                        "Mehrere Kursreihen gefunden. Bitte den gesamten Katalog synchronisieren.");
            }
            var selected = candidates.keySet().iterator().next();
            var revisions = new HashMap<LocalDate, Instant>();
            var prices = new ArrayList<PriceInput>();
            for (var row : candidates.get(selected)) {
                LocalDate date = LocalDate.parse(row.path("date").asText());
                if (date.isBefore(from) || date.isAfter(to)
                        || revisions.put(date, Instant.parse(row.path("updatedAt").asText())) != null) {
                    throw MarketDataClient.invalid();
                }
                prices.add(new PriceInput(date, amount(row,"open"), amount(row,"high"), amount(row,"low"),
                        amount(row,"close"), amount(row,"volume"), null, amount(row,"adjustedClose")));
            }
            var feed = FeedMapping.of(selected.source().substring("EODHD.".length()), selected.currency(), false);
            if (!selected.source().equals(feed.source()) || !selected.currency().equals(feed.currency())) throw MarketDataClient.invalid();
            var batch = new PriceBatchInput(feed.source(), feed.currency(), List.copyOf(prices));
            MarketValidation.priceBatch(batch);
            return Optional.of(new Quotes(batch, Map.copyOf(revisions)));
        } catch (ApiProblem | java.time.DateTimeException | IllegalArgumentException e) {
            throw MarketDataClient.invalid();
        }
    }

    // Fetch the complete, small event list even for a short price window.
    // Older splits may have been published after the last price update.
    static List<ActionInput> splits(MarketDataClient client, MarketDataClient.Key key, String id) {
        if (key.assetCode() != null) return List.of();
        var actions = new ArrayList<ActionInput>();
        var dates = new HashSet<LocalDate>();
        try {
            client.rows("splits", key, "", row -> {
                String source = row.path("source").asText();
                var date = LocalDate.parse(row.path("exDate").asText());
                var newer = row.path("newUnits");
                var older = row.path("oldUnits");
                if (!(source.equals("EODHD") || source.equals("MANUAL")) || !dates.add(date) || date.getYear() < 1900 || date.getYear() > 2100
                        || !newer.isIntegralNumber() || !newer.canConvertToInt() || newer.intValue() <= 0
                        || !older.isIntegralNumber() || !older.canConvertToInt() || older.intValue() <= 0
                        || newer.intValue() == older.intValue()) throw MarketDataClient.invalid();
                actions.add(new ActionInput(id, date, newer.decimalValue(), older.decimalValue(), source));
            });
            return List.copyOf(actions);
        } catch (java.time.DateTimeException e) {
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
            client.rows("reports", new MarketDataClient.Key(instrument.isin(), null), "&to=" + through, row -> {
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
