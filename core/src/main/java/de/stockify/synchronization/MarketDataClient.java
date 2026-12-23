package de.stockify.synchronization;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.stockify.shared.ApiProblem;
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
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Server-side access to the configured service. Never forward the key on redirects. */
@Startup
@ApplicationScoped
class MarketDataClient {
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_RETRY_SECONDS = 5;
    private static final Pattern NEXT = Pattern.compile("</api/([a-z-]+)[?]([^>]+)>; rel=\"next\"");
    private final ProviderHttp http;
    private final ObjectReader json;
    private final URI base;
    private final String key;
    private final String adminKey;
    private final ObjectMapper mapper;

    @Inject
    MarketDataClient(ProviderHttp http, ObjectMapper mapper,
            @ConfigProperty(name = "stockify.market.data-url") Optional<String> url,
            @ConfigProperty(name = "stockify.market.data-api-key") Optional<String> token,
            @ConfigProperty(name = "stockify.market.data-admin-key") Optional<String> adminToken) {
        this.mapper = mapper;
        this.http = http;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        String address = url.orElse("").strip();
        key = token.orElse("").strip();
        if (address.isEmpty() != key.isEmpty() || (!key.isEmpty() && !key.matches("[!-~]+"))) {
            throw new IllegalArgumentException("Configure STOCKIFY_MARKET_DATA_URL and STOCKIFY_MARKET_DATA_API_KEY together, without a Bearer prefix.");
        }
        adminKey = adminToken.orElse("").strip();
        if (!adminKey.isEmpty() && (key.isEmpty() || key.equals(adminKey) || !adminKey.matches("[!-~]+")))
            throw new IllegalArgumentException("Configure a separate STOCKIFY_MARKET_DATA_ADMIN_KEY with the read connection.");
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
        if (clean.matches(".*/api/v[0-9]+")) {
            throw new IllegalArgumentException("Remove the API version from STOCKIFY_MARKET_DATA_URL. Use the service URL or its /api base.");
        }
        return URI.create(clean + (clean.endsWith("/api") ? "/" : "/api/"));
    }

    boolean enabled() { return base != null; }

    boolean canManage() { return !adminKey.isEmpty(); }

    String endpoint() { return base.toString(); }

    private record Body<T>(T value, String problem) {}
    private record Page(JsonNode rows, HttpHeaders headers) {}

    private <T> HttpResponse<Body<T>> get(String path, String media,
            Supplier<HttpResponse.BodySubscriber<T>> body, Duration timeout) {
        return read(path, media, body, timeout, null);
    }

    private <T> HttpResponse<Body<T>> read(String path, String media,
            Supplier<HttpResponse.BodySubscriber<T>> body, Duration timeout, String selection) {
        var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(timeout)
                .header("Accept", media + ", application/problem+json").header("Authorization", "Bearer " + key);
        if (selection != null) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(selection));
        var request = builder.build();
        try {
            for (int attempt = 0; ; attempt++) {
                HttpResponse<Body<T>> response = http.sendMarketData(request, info -> {
                    if (info.statusCode() == 200) {
                        return HttpResponse.BodySubscribers.mapping(body.get(), value -> new Body<>(value, ""));
                    }
                    if (info.statusCode() == 401 || info.statusCode() == 403 || info.statusCode() == 429
                            || !hasType(info.headers(), "application/problem+json")) {
                        return HttpResponse.BodySubscribers.replacing(new Body<>(null, ""));
                    }
                    var bytes = HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), 16 * 1024);
                    return HttpResponse.BodySubscribers.mapping(bytes, data -> new Body<>(null, problemCode(data, info.statusCode())));
                });
                int status = response.statusCode();
                if (status == 200) {
                    if (!hasType(response.headers(), media)) throw invalid();
                    return response;
                }
                if (status == 429) {
                    String delay = response.headers().firstValue("Retry-After").orElse("");
                    int seconds = delay.matches("[0-9]{1,9}") ? Integer.parseInt(delay) : -1;
                    if (attempt == 0 && seconds >= 0 && seconds <= MAX_RETRY_SECONDS) {
                        Thread.sleep(Duration.ofSeconds(seconds));
                        continue;
                    }
                    String hint = seconds > 0 ? " In " + seconds + " Sekunden erneut versuchen." : "";
                    throw new ProviderError("RATE_LIMITED", "Market Data begrenzt derzeit die Anfragen." + hint);
                }
                throw failure(status, response.body().problem());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ProviderError("INTERRUPTED", "Market-Data-Abruf unterbrochen.");
        } catch (IOException ex) {
            throw new ProviderError("MARKET_DATA_IO", "Market Data konnte nicht vollständig abgerufen werden.");
        }
    }

    private static boolean hasType(HttpHeaders headers, String media) {
        return media.equalsIgnoreCase(headers.firstValue("Content-Type").orElse("").split(";", 2)[0].strip());
    }

    private String problemCode(byte[] bytes, int status) {
        try {
            JsonNode problem = json.readTree(bytes);
            if (problem != null && problem.path("status").asInt() == status) return problem.path("code").asText("");
        } catch (IOException ignored) {
            // Malformed error bodies must not mask the HTTP status.
        }
        return "";
    }

    // Only local messages and recognized codes may reach logs, sync history and the UI.
    private static ProviderError failure(int status, String code) {
        if (status == 401) return new ProviderError("MARKET_DATA_AUTH", "Market Data lehnt den Leseschlüssel ab.");
        if (status == 403) return new ProviderError("MARKET_DATA_FORBIDDEN", "Der Schlüssel hat keine Leseberechtigung für diese Market-Data-Ressource.");
        return switch (code) {
            case "bad_request" -> new ProviderError("MARKET_DATA_QUERY", "Market Data lehnt die Abfrage ab. Bitte die API-Version prüfen.");
            case "not_found" -> new ProviderError("MARKET_DATA_NOT_FOUND", "Die angefragte Market-Data-Ressource wurde nicht gefunden.");
            case "service_unavailable" -> new ProviderError("MARKET_DATA_UNAVAILABLE", "Market Data ist vorübergehend nicht verfügbar.");
            default -> new ProviderError("MARKET_DATA_HTTP", "Market Data antwortet mit HTTP " + status + ".");
        };
    }

    private Page page(String path) {
        // The unpaged catalog includes a quote per instrument. Keep room for 30,000 selections.
        long maxBytes = path.equals("sync-catalog") ? 32L << 20 : 8L << 20;
        var response = get(path, "application/json", () -> HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofByteArray(), maxBytes), Duration.ofSeconds(15));
        try {
            JsonNode result = json.readTree(response.body().value());
            if (result == null || result.isMissingNode()) throw invalid();
            return new Page(result, response.headers());
        } catch (IOException e) {
            throw invalid();
        }
    }

    String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot encode Market Data request", e);
        }
    }

    MarketDataSelection selection(String data) {
        try {
            return mapper.readValue(data, MarketDataSelection.class);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read Market Data selection", e);
        }
    }

    <T> T fetch(String path, Class<T> type) {
        try {
            var result = mapper.treeToValue(json(path), type);
            if (result == null) throw invalid();
            return result;
        } catch (IOException e) {
            throw ApiProblem.badGateway(invalid().getMessage());
        } catch (ProviderError error) {
            throw ApiProblem.badGateway(error.getMessage());
        }
    }

    // Only the management resource constructs these paths. Writes are never retried.
    long write(String method, String path, Object input) {
        if (!canManage()) throw ApiProblem.forbidden("Market-Data-Verwaltung ist nicht konfiguriert.");
        var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + adminKey).header("Accept", "application/json, application/problem+json");
        if (input != null) builder.header("Content-Type", "application/json");
        var request = builder.method(method, input == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(encode(input))).build();
        try {
            var response = http.sendMarketData(request, _ -> HttpResponse.BodySubscribers.limiting(
                    HttpResponse.BodySubscribers.ofByteArray(), 64 * 1024));
            return switch (response.statusCode()) {
                case 201, 202 -> {
                    if (!method.equals("POST")) yield 0;
                    var result = json.readTree(response.body());
                    if (result == null || !result.path("id").canConvertToLong() || result.path("id").asLong() < 1)
                        throw ApiProblem.badGateway("Antwort unklar. Prüfe den Dienst vor einem erneuten Versuch.");
                    yield result.path("id").longValue();
                }
                case 204 -> 0;
                case 400, 422 -> throw ApiProblem.badRequest("Market Data lehnt die Eingaben ab. Bitte Kennungen und Felder prüfen.");
                case 401, 403 -> throw ApiProblem.badGateway("Market Data akzeptiert den Admin-Schlüssel nicht.");
                case 404 -> throw ApiProblem.notFound("Eintrag in Market Data nicht gefunden.");
                case 409 -> throw ApiProblem.conflict("Konflikt in Market Data. Kennung, abhängige Daten oder laufende Aufträge prüfen.");
                default -> throw ApiProblem.badGateway("Market Data antwortet mit HTTP " + response.statusCode() + ".");
            };
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiProblem.badGateway("Market-Data-Anfrage unterbrochen.");
        } catch (IOException e) {
            throw ApiProblem.badGateway("Antwort fehlt. Prüfe den Dienst vor einem erneuten Versuch.");
        }
    }

    private JsonNode json(String path) {
        return page(path).rows();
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

    void rows(String dataset, Key key, String filters, Consumer<JsonNode> accept) {
        if (!key.valid()) throw new ProviderError("MISSING_IDENTIFIER", "ISIN oder Kryptokürzel fehlt.");
        String field = key.assetCode() == null ? "isin" : "assetCode";
        String value = key.assetCode() == null ? key.isin() : key.assetCode();
        String other = key.assetCode() == null ? "assetCode" : "isin";
        String query = field + "=" + value + filters + "&limit=" + PAGE_SIZE;
        String first = dataset + "?" + query;
        var seen = new HashSet<String>();
        String path = first;
        while (true) {
            Page page = page(path);
            JsonNode rows = page.rows();
            if (!rows.isArray() || rows.size() > PAGE_SIZE) throw invalid();
            for (var row : rows) {
                if (!value.equals(row.path(field).textValue()) || row.has(other)
                        || !row.path("provider").isTextual()) throw invalid();
                accept.accept(row);
            }
            var links = page.headers().allValues("Link");
            if (links.isEmpty()) return;
            if (rows.isEmpty() || links.size() != 1) throw invalid();
            String cursor = nextCursor(links.getFirst(), dataset, query);
            if (!seen.add(cursor)) throw invalid();
            path = first + "&cursor=" + cursor;
        }
    }

    // Rebuild on our configured base (including a reverse proxy prefix). A link
    // must not redirect bearer credentials or change instrument, filters or limit.
    private static String nextCursor(String link, String dataset, String query) {
        var next = NEXT.matcher(link);
        if (!next.matches() || !dataset.equals(next.group(1))) throw invalid();
        var expected = new HashSet<>(Arrays.asList(query.split("&")));
        String cursor = null;
        for (String part : next.group(2).split("&", -1)) {
            if (part.startsWith("cursor=") && cursor == null) {
                cursor = part.substring("cursor=".length());
                if (!cursor.matches("[a-zA-Z0-9_-]{1,1024}")) throw invalid();
            } else if (!expected.remove(part)) {
                throw invalid();
            }
        }
        if (cursor == null || !expected.isEmpty()) throw invalid();
        return cursor;
    }

    // Use the source clock before opening the export snapshot. Replay an overlap
    // on the next pull so writes in flight are read again.
    Instant download(Path file, Instant watermark, boolean full, long maxBytes) {
        return download(file, watermark, full, maxBytes, null);
    }

    Instant download(Path file, Instant watermark, boolean full, long maxBytes, String selection) {
        Instant start;
        try {
            start = Instant.parse(json("status").path("asOf").asText());
        } catch (java.time.DateTimeException e) {
            throw invalid();
        }
        if (watermark != null && start.isBefore(watermark)) throw invalid();
        String since = full || watermark == null ? null : watermark.minus(Duration.ofHours(1)).toString();
        String query = "";
        if (since != null) {
            if (selection == null) query = "?updatedSince=" + URLEncoder.encode(since, StandardCharsets.UTF_8);
            else {
                ObjectNode body = mapper.valueToTree(selection(selection));
                selection = encode(body.put("updatedSince", since));
            }
        }
        read("exports/market-data.zip" + query, "application/zip", () -> HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofFile(file), maxBytes), Duration.ofMinutes(5), selection);
        return start;
    }

    static ProviderError invalid() {
        return new ProviderError("MARKET_DATA_INVALID", "Market Data hat unerwartete oder widersprüchliche Daten geliefert.");
    }
}
