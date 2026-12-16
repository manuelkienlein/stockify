package de.stockify.synchronization;

import com.fasterxml.jackson.databind.JsonNode;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketEventsService.ActionInput;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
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
    private record Series(String symbol, String currency, long listingId) {}

    private static String filter(ProviderId provider, String symbol) {
        return "&provider=" + provider.name() + (symbol == null ? "" :
                "&providerSymbol=" + URLEncoder.encode(symbol, StandardCharsets.UTF_8));
    }

    static Optional<Quotes> prices(MarketDataClient client, MarketDataClient.Key key, FeedMapping mapping, LocalDate from, LocalDate to) {
        try {
            var result = readPrices(client, key, mapping, from, to);
            // A missing coin pair may have a unique stored alternative. Never
            // relax the selection after a failed request or for a security.
            if (result.isEmpty() && key.assetCode() != null && mapping != null) {
                return readPrices(client, key, null, from, to);
            }
            return result;
        } catch (ApiProblem | java.time.DateTimeException | IllegalArgumentException e) {
            throw MarketDataClient.invalid();
        }
    }

    private static Optional<Quotes> readPrices(MarketDataClient client, MarketDataClient.Key key, FeedMapping mapping,
                                               LocalDate from, LocalDate to) {
        var series = new HashSet<Series>();
        var revisions = new HashMap<LocalDate, Instant>();
        var prices = new ArrayList<PriceInput>();
        String query = filter(ProviderId.EODHD, mapping == null ? null : mapping.symbol()) + "&from=" + from + "&to=" + to;
        client.rows("prices", key, query, row -> {
            String symbol = row.path("providerSymbol").asText("");
            String currency = row.path("currency").asText("");
            var listing = row.path("listingId");
            if (!"EODHD".equals(row.path("provider").textValue()) || !row.path("providerSymbol").isTextual()
                    || !listing.isIntegralNumber() || !listing.canConvertToLong() || listing.longValue() <= 0
                    || mapping != null && (!mapping.symbol().equals(symbol) || !mapping.currency().equals(currency))
                    || key.assetCode() != null && !symbol.equals(key.assetCode() + "-" + currency + ".CC")) {
                throw MarketDataClient.invalid();
            }
            series.add(new Series(symbol, currency, listing.longValue()));
            if (series.size() > 1) {
                throw new ProviderError("MARKET_DATA_AMBIGUOUS",
                        "Mehrere Kursreihen gefunden. Bitte den gesamten Katalog synchronisieren.");
            }
            LocalDate date = LocalDate.parse(row.path("date").asText());
            Instant sourceUpdated = Instant.parse(row.path("sourceUpdatedAt").asText());
            if (date.isBefore(from) || date.isAfter(to) || sourceUpdated.isAfter(Instant.parse(row.path("updatedAt").asText()))
                    || revisions.put(date, sourceUpdated) != null) {
                throw MarketDataClient.invalid();
            }
            prices.add(new PriceInput(date, amount(row,"open"), amount(row,"high"), amount(row,"low"),
                    amount(row,"close"), amount(row,"volume"), null, amount(row,"adjustedClose")));
        });
        if (series.isEmpty()) return Optional.empty();
        var selected = series.iterator().next();
        var feed = FeedMapping.of(selected.symbol(), selected.currency(), false);
        if (!selected.symbol().equals(feed.symbol()) || !selected.currency().equals(feed.currency())) throw MarketDataClient.invalid();
        var batch = new PriceBatchInput(feed.source(), feed.currency(), List.copyOf(prices));
        MarketValidation.priceBatch(batch);
        return Optional.of(new Quotes(batch, Map.copyOf(revisions)));
    }

    // Fetch the complete, small event list even for a short price window.
    // Older splits may have been published after the last price update.
    static List<ActionInput> splits(MarketDataClient client, MarketDataClient.Key key, String id) {
        if (key.assetCode() != null) return List.of();
        var actions = new ArrayList<ActionInput>();
        var dates = new HashSet<LocalDate>();
        try {
            client.rows("splits", key, "", row -> {
                String source = row.path("provider").asText();
                var date = LocalDate.parse(row.path("exDate").asText());
                var newer = row.path("newUnits");
                var older = row.path("oldUnits");
                if (row.has("providerSymbol") || !(source.equals("EODHD") || source.equals("MANUAL")) || !dates.add(date) || date.getYear() < 1900 || date.getYear() > 2100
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
            client.rows("reports", new MarketDataClient.Key(instrument.isin(), null), filter(provider, expected) + "&to=" + through, row -> {
                if (!provider.name().equals(row.path("provider").textValue()) || !row.path("providerSymbol").isTextual()) {
                    throw MarketDataClient.invalid();
                }
                String actual = provider.name() + "." + row.path("providerSymbol").textValue();
                if (source != null && !actual.equals(source)) throw MarketDataClient.invalid();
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
