package de.stockify.synchronization;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import de.stockify.marketdata.MarketModels.InstrumentKind;
import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Read-only access to the configured service. Never forward the key on redirects. */
@Startup
@ApplicationScoped
class MarketDataClient {
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 20;
    private final ProviderHttp http;
    private final ObjectReader json;
    private final URI base;
    private final String key;

    @Inject
    MarketDataClient(ProviderHttp http, ObjectMapper mapper,
            @ConfigProperty(name = "stockify.market.data-url") Optional<String> url,
            @ConfigProperty(name = "stockify.market.data-api-key") Optional<String> token) {
        this.http = http;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        String address = url.orElse("").strip();
        key = token.orElse("").strip();
        if (address.isEmpty() != key.isEmpty() || (!key.isEmpty() && !key.matches("[!-~]+"))) {
            throw new IllegalArgumentException("Configure STOCKIFY_MARKET_DATA_URL and STOCKIFY_MARKET_DATA_API_KEY together, without a Bearer prefix.");
        }
        base = address.isEmpty() ? null : apiBase(address);
    }

    private static URI apiBase(String address) {
        URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid STOCKIFY_MARKET_DATA_URL");
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getPort() > 65535) {
            throw new IllegalArgumentException("Use an HTTP(S) Market Data base URL without credentials, query or fragment.");
        }
        String clean = address.replaceFirst("/+$", "");
        return URI.create(clean + (clean.endsWith("/api/v1") ? "/" : "/api/v1/"));
    }

    boolean enabled() { return base != null; }

    String endpoint() { return base.toString(); }

    private <T> T get(String path, String media, HttpResponse.BodySubscriber<T> body, Duration timeout) {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(timeout)
                .header("Accept", media).header("Authorization", "Bearer " + key).GET().build();
        try {
            var response = http.sendMarketData(request, info -> info.statusCode() == 200
                    ? body : HttpResponse.BodySubscribers.replacing(null));
            return switch (response.statusCode()) {
                case 200 -> {
                    String format = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
                    if (!media.equalsIgnoreCase(format)) throw invalid();
                    yield response.body();
                }
                case 401, 403 -> throw new ProviderError("MARKET_DATA_AUTH", "Market Data lehnt den Zugriff ab. Bitte den Leseschlüssel prüfen.");
                case 429 -> throw new ProviderError("RATE_LIMITED", "Market Data begrenzt derzeit die Anfragen.");
                default -> throw new ProviderError("MARKET_DATA_HTTP", "Market Data antwortet mit HTTP " + response.statusCode() + ".");
            };
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ProviderError("INTERRUPTED", "Market-Data-Abruf unterbrochen.");
        } catch (IOException ex) {
            throw new ProviderError("MARKET_DATA_IO", "Market Data konnte nicht vollständig abgerufen werden.");
        }
    }

    private JsonNode json(String path) {
        byte[] bytes = get(path, "application/json", HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofByteArray(), 8L << 20), Duration.ofSeconds(15));
        try {
            JsonNode result = json.readTree(bytes);
            if (result == null || result.isMissingNode()) throw invalid();
            return result;
        } catch (IOException e) {
            throw invalid();
        }
    }

    MarketDataStatus status() {
        return MarketDataStatus.read(json("status"));
    }

    record Key(String isin, String assetCode) {
        static Key forInstrument(InstrumentKind kind, String isin, String symbol) {
            String asset = kind == InstrumentKind.CRYPTO && isin == null && symbol != null
                    ? symbol.strip().toUpperCase(Locale.ROOT) : null;
            return new Key(isin, asset);
        }

        boolean valid() {
            return assetCode != null ? isin == null && assetCode.matches("[A-Z0-9][A-Z0-9.-]{0,15}")
                    : isin != null && isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]");
        }
    }

    void rows(String dataset, Key key, String range, Consumer<JsonNode> accept) {
        if (!key.valid()) throw new ProviderError("MISSING_IDENTIFIER", "ISIN oder Kryptokürzel fehlt.");
        String field = key.assetCode() == null ? "isin" : "assetCode";
        String value = key.assetCode() == null ? key.isin() : key.assetCode();
        String other = key.assetCode() == null ? "assetCode" : "isin";
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode rows = json(dataset + "?" + field + "=" + value + range + "&limit=" + PAGE_SIZE + "&offset=" + (page * PAGE_SIZE));
            if (!rows.isArray() || rows.size() > PAGE_SIZE) throw invalid();
            for (var row : rows) {
                if (!value.equals(row.path(field).textValue()) || !row.path(other).asText("").isEmpty()
                        || !row.path("source").isTextual()) throw invalid();
                accept.accept(row);
            }
            if (rows.size() < PAGE_SIZE) return;
        }
        throw invalid();
    }

    // Use the source clock before opening the export snapshot. Replay an overlap
    // on the next pull so writes in flight are read again.
    Instant download(Path file, Instant watermark, boolean full, long maxBytes) {
        Instant start;
        try {
            start = Instant.parse(json("status").path("asOf").asText());
        } catch (java.time.DateTimeException e) {
            throw invalid();
        }
        if (watermark != null && start.isBefore(watermark)) throw invalid();
        String query = full || watermark == null ? "" : "?updatedSince=" + URLEncoder.encode(
                watermark.minus(Duration.ofHours(1)).toString(), StandardCharsets.UTF_8);
        get("exports/market-data.zip" + query, "application/zip", HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofFile(file), maxBytes), Duration.ofMinutes(5));
        return start;
    }

    static ProviderError invalid() {
        return new ProviderError("MARKET_DATA_INVALID", "Market Data hat unerwartete oder widersprüchliche Daten geliefert.");
    }
}
