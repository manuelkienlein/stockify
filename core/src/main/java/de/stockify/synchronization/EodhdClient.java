package de.stockify.synchronization;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketEventsService.ActionInput;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import static de.stockify.marketdata.MarketModels.FiscalPeriod.FY;
import static de.stockify.marketdata.MarketModels.FundamentalsInput;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;
import static de.stockify.marketdata.MarketModels.PriceInput;

@ApplicationScoped
class EodhdClient implements PriceProvider, ReportProvider {
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final long MAX_RESPONSE_BYTES = 8L * 1024 * 1024;
    private final ProviderHttp http;
    private final ObjectReader json;
    private final URI origin;
    private final EodhdQuota quota;
    private final String token;

    @Inject
    EodhdClient(ObjectMapper mapper, ProviderHttp http, EodhdQuota quota,
                @ConfigProperty(name = "stockify.market.eodhd-token") Optional<String> token,
                @ConfigProperty(name = "stockify.market.eodhd-base-url") String baseUrl) {
        this.http = http;
        this.json = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.origin = providerOrigin(baseUrl);
        this.quota = quota;
        this.token = token.orElse("").strip();
    }

    @Override
    public ProviderId source() {
        return ProviderId.EODHD;
    }

    @Override
    public boolean enabled() {
        return !token.isEmpty();
    }

    @Override
    public List<PriceInput> prices(FeedMapping mapping, LocalDate from, LocalDate to) {
        JsonNode data = request("/api/eod/" + mapping.symbol(),
                "&period=d&order=a&from=" + from + "&to=" + to, EodhdQuota.PRICES_COST);
        return parsePrices(data, mapping.source(), mapping.currency(), from, to);
    }

    @Override
    public List<ActionInput> splits(String id, FeedMapping mapping, LocalDate through) {
        // A late split affects older prices even when the price request only covers recent days.
        return parseSplits(request("/api/splits/" + mapping.symbol(), "&to=" + through, EodhdQuota.SPLITS_COST), id, through);
    }

    static List<ActionInput> parseSplits(JsonNode data, String id, LocalDate through) {
        if (data == null || !data.isArray() || data.size() > 10000) throw invalidData();
        var dates = new HashSet<LocalDate>();
        var actions = new ArrayList<ActionInput>();
        for (var row : data) {
            var day = date(row.path("date").asText());
            var ratio = row.path("split").asText();
            if (day.getYear() < 1900 || day.getYear() > 2100 || day.isAfter(through) || !dates.add(day)
                    || !ratio.matches("[0-9]{1,20}([.][0-9]{1,18})?/[0-9]{1,20}([.][0-9]{1,18})?")) throw invalidData();
            var parts = ratio.split("/");
            // Match Market Data's exact reduction, e.g. 1.5 / 1 becomes 3 / 2.
            var newer = new BigDecimal(parts[0]).setScale(18).unscaledValue();
            var older = new BigDecimal(parts[1]).setScale(18).unscaledValue();
            if (newer.signum() == 0 || older.signum() == 0 || newer.equals(older)) throw invalidData();
            var gcd = newer.gcd(older);
            newer = newer.divide(gcd);
            older = older.divide(gcd);
            if (newer.bitLength() > 31 || older.bitLength() > 31) throw invalidData();
            actions.add(new ActionInput(id, day, new BigDecimal(newer), new BigDecimal(older), "EODHD"));
        }
        return actions;
    }

    @Override
    public Download reports(Profile profile, String cik, LocalDate through, Map<String, Download> cache) {
        if (!enabled() || profile.providerSymbol() == null) {
            throw ApiProblem.conflict("Für EODHD sind ein API-Token und ein gespeichertes EODHD-Symbol erforderlich.");
        }
        var mapping = FeedMapping.of(profile.providerSymbol(), profile.quoteCurrency(), true);
        String issuer = profile.issuer() == null ? profile.instrument().name() : profile.issuer();
        JsonNode data = request("/api/v1.1/fundamentals/" + mapping.symbol(), "&filter=Financials",
                EodhdQuota.FUNDAMENTALS_COST);
        return new Download(mapping.source(), issuer, parseFundamentals(data, through));
    }

    private JsonNode request(String path, String query, int cost) {
        URI uri = origin.resolve(path + "?fmt=json&api_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8) + query);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json").GET().build();
        quota.reserve(cost);
        try {
            var response = http.send(source(), request, MAX_RESPONSE_BYTES);
            int status = response.statusCode();
            if (status != 200) {
                throw switch (status) {
                    case 401, 403 -> new ProviderError("ACCESS_DENIED", "EODHD rejected the token or endpoint access.");
                    case 404 -> new ProviderError("SYMBOL_NOT_FOUND", "EODHD did not find the configured symbol.");
                    case 402, 429 -> rateLimited(response);
                    default -> new ProviderError("UPSTREAM_HTTP_ERROR", "EODHD returned HTTP " + status + ".");
                };
            }
            return json.readTree(response.body());
        } catch (com.fasterxml.jackson.core.JacksonException exception) {
            throw invalidData();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ProviderError("INTERRUPTED", "Market sync was interrupted.");
        } catch (IOException exception) {
            // The request URI contains the provider token. Keep exception text out of responses and logs.
            throw new ProviderError("UPSTREAM_UNAVAILABLE", "Could not read the EODHD response.");
        }
    }

    private ProviderError rateLimited(HttpResponse<?> response) {
        Instant now = Instant.now();
        Instant retryAt = response.statusCode() == 402 ? EodhdQuota.resetAt(now)
                : retryAt(response.headers().firstValue("Retry-After").orElse(""), now);
        quota.blockUntil(retryAt);
        return new ProviderError("RATE_LIMITED", "EODHD hat das Abruflimit erreicht. Bitte später erneut versuchen.");
    }

    private static Instant retryAt(String header, Instant now) {
        try {
            if (header.matches("[0-9]{1,9}")) return now.plusSeconds(Math.max(1, Long.parseLong(header)));
            var value = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            if (value.isAfter(now)) return value;
        } catch (DateTimeParseException ignored) {
            // EODHD may reply without a Retry-After header.
        }
        return now.plusSeconds(60);
    }

    static URI providerOrigin(String value) {
        URI uri;
        try {
            uri = URI.create(value.strip());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid EODHD base URL.");
        }
        String host = uri.getHost();
        boolean official = "https".equals(uri.getScheme()) && "eodhd.com".equals(host) && uri.getPort() == -1;
        boolean local = "http".equals(uri.getScheme()) && host != null && LOOPBACK.contains(host) && uri.getPort() <= 65535;
        if ((!official && !local) || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || (!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
            throw new IllegalStateException("EODHD base URL must be https://eodhd.com or an HTTP loopback origin for tests.");
        }
        return uri;
    }

    static List<PriceInput> parsePrices(JsonNode data, String source, String currency, LocalDate from, LocalDate to) {
        if (data == null || !data.isArray() || data.size() > 730) {
            throw invalidData();
        }
        if (data.isEmpty()) {
            return List.of();
        }
        List<PriceInput> prices = new ArrayList<>();
        for (JsonNode row : data) {
            LocalDate date = date(row.path("date").asText());
            if (date.isBefore(from) || date.isAfter(to)) {
                throw invalidData();
            }
            prices.add(new PriceInput(date, decimal(row.path("open")), decimal(row.path("high")),
                    decimal(row.path("low")), decimal(row.path("close")), decimal(row.path("volume")),null,decimal(row.path("adjusted_close"))));
        }
        try {
            return MarketValidation.priceBatch(new PriceBatchInput(source, currency, prices)).prices();
        } catch (ApiProblem exception) {
            throw invalidData();
        }
    }

    static List<FundamentalsInput> parseFundamentals(JsonNode data, LocalDate through) {
        if (data == null || !data.isObject()) {
            throw invalidData();
        }
        JsonNode financials = data.has("Financials") ? data.path("Financials") : data;
        if (!financials.isObject() || (!financials.isEmpty() && !financials.has("Income_Statement")
                && !financials.has("Balance_Sheet") && !financials.has("Cash_Flow"))) {
            throw invalidData();
        }
        Map<Period, EnumMap<AnnualMetric, BigDecimal>> periods = new HashMap<>();
        for (AnnualMetric metric : AnnualMetric.values()) {
            JsonNode statement = financials.path(metric.statement);
            JsonNode annual = statement.path("yearly");
            if (annual.isMissingNode() || annual.isNull()) continue;
            if (!annual.isObject() && !(annual.isArray() && annual.isEmpty())) throw invalidData();
            for (var entry : annual.properties()) {
                JsonNode row = entry.getValue();
                LocalDate date = date(entry.getKey());
                if (date.isAfter(through) || date.isBefore(through.minusYears(20))) continue;
                BigDecimal value = decimal(row.path(metric.field));
                if (value == null) continue;
                String currency;
                try {
                    currency = MarketValidation.currency(row.path("currency_symbol").asText(statement.path("currency_symbol").asText()));
                } catch (ApiProblem exception) {
                    throw invalidData();
                }
                periods.computeIfAbsent(new Period(date, currency), _ -> new EnumMap<>(AnnualMetric.class)).put(metric, value);
            }
        }
        Set<YearCurrency> selected = new HashSet<>();
        return periods.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(Period::date).reversed().thenComparing(Period::currency)))
                .filter(row -> selected.add(new YearCurrency(row.getKey().date().getYear(), row.getKey().currency())))
                .map(row -> toFundamentals(row.getKey(), row.getValue()))
                .toList();
    }

    private static FundamentalsInput toFundamentals(Period period, Map<AnnualMetric, BigDecimal> values) {
        return new FundamentalsInput(period.date(), period.date().getYear(), FY, period.currency(),
                values.get(AnnualMetric.REVENUE), values.get(AnnualMetric.OPERATING_INCOME), values.get(AnnualMetric.NET_INCOME),
                null, null, values.get(AnnualMetric.ASSETS), values.get(AnnualMetric.FREE_CASH_FLOW));
    }

    private static LocalDate date(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalidData();
        }
    }

    private static BigDecimal decimal(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return null;
        try {
            if (node.isNumber()) return node.decimalValue();
            if (node.isTextual() && node.textValue().length() <= 80) return new BigDecimal(node.textValue());
        } catch (NumberFormatException exception) {
            throw invalidData();
        }
        throw invalidData();
    }

    private static ProviderError invalidData() {
        return new ProviderError("INVALID_UPSTREAM_DATA", "EODHD returned an unexpected or invalid data format.");
    }

    private enum AnnualMetric {
        REVENUE("Income_Statement", "totalRevenue"),
        OPERATING_INCOME("Income_Statement", "operatingIncome"),
        NET_INCOME("Income_Statement", "netIncome"),
        ASSETS("Balance_Sheet", "totalAssets"),
        FREE_CASH_FLOW("Cash_Flow", "freeCashFlow");

        private final String statement;
        private final String field;

        AnnualMetric(String statement, String field) {
            this.statement = statement;
            this.field = field;
        }
    }

    private record Period(LocalDate date, String currency) {}
    private record YearCurrency(int year, String currency) {}
}
