package de.stockify.market;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import de.stockify.shared.ApiProblem;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static de.stockify.market.MarketModels.FundamentalsInput;

@ApplicationScoped
class SecEdgarClient {
    private static final URI DATA = URI.create("https://data.sec.gov/");
    private static final URI TICKERS = URI.create("https://www.sec.gov/files/company_tickers.json");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final long MAX_RESPONSE_BYTES = 32L * 1024 * 1024;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectReader json;
    private final String contact;
    private Map<String, String> tickers = Map.of();
    private Instant tickersExpire = Instant.EPOCH;
    private long lastRequest;
    private volatile Instant pausedUntil = Instant.EPOCH;

    @Inject
    SecEdgarClient(ObjectMapper mapper, @ConfigProperty(name = "stockify.market.sec-contact") Optional<String> contact) {
        this.json = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.contact = contact.orElse("").strip();
    }

    boolean enabled() {
        return contact.matches("[!-~]+@[!-~]+\\.[!-~]+");
    }

    synchronized String lookup(String symbol) {
        if (Instant.now().isAfter(tickersExpire)) {
            Map<String, String> directory = new HashMap<>();
            for (JsonNode company : request(TICKERS)) {
                String ticker = company.path("ticker").asText();
                String cik = company.path("cik_str").asText();
                if (!ticker.isBlank() && cik.matches("[0-9]{1,10}")) directory.put(tickerKey(ticker), cik(cik));
            }
            if (directory.isEmpty()) throw ApiProblem.badGateway("Das SEC-Tickerverzeichnis ist leer.");
            tickers = Map.copyOf(directory);
            tickersExpire = Instant.now().plus(Duration.ofDays(1));
        }
        String result = tickers.get(tickerKey(symbol));
        if (result == null) throw ApiProblem.notFound("Kein SEC-Eintrag für diesen Ticker gefunden. Gib die CIK des Unternehmens ein.");
        return result;
    }

    CompanyReports reports(String cik, LocalDate today) {
        String company = "CIK" + cik(cik) + ".json";
        JsonNode submissions = request(DATA.resolve("submissions/" + company));
        JsonNode facts = request(DATA.resolve("api/xbrl/companyfacts/" + company));
        if (!submissions.path("filings").path("recent").isObject() || !facts.path("facts").isObject()) {
            throw ApiProblem.badGateway("Die SEC hat keine verwertbaren Berichtsdaten geliefert.");
        }
        return new CompanyReports(facts.path("entityName").asText(submissions.path("name").asText()),
                SecEdgarReports.parse(submissions.path("filings").path("recent"), facts.path("facts"), today));
    }

    static String cik(String value) {
        if (value == null || !value.strip().matches("[0-9]{1,10}") || Long.parseLong(value.strip()) == 0) {
            throw ApiProblem.badRequest("Die SEC-CIK muss aus 1 bis 10 Ziffern bestehen und größer als null sein.");
        }
        String digits = value.strip();
        return "0".repeat(10 - digits.length()) + digits;
    }

    private static String tickerKey(String value) {
        return value.strip().toUpperCase(Locale.ROOT).replace('.', '-');
    }

    private JsonNode request(URI uri) {
        if (!enabled()) throw ApiProblem.conflict("Für SEC EDGAR fehlt eine Kontakt-E-Mail in STOCKIFY_MARKET_SEC_CONTACT.");
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
                .header("User-Agent", "Stockify " + contact).header("Accept", "application/json").GET().build();
        try {
            reserveRequest();
            var response = http.send(request, _ ->
                    HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), MAX_RESPONSE_BYTES));
            return switch (response.statusCode()) {
                case 200 -> json.readTree(response.body());
                case 404 -> throw ApiProblem.notFound("Die SEC hat für dieses Unternehmen keine Daten gefunden.");
                case 403, 429 -> {
                    pausedUntil = Instant.now().plusSeconds(60);
                    throw ApiProblem.tooManyRequests("SEC EDGAR hat den Abruf vorübergehend begrenzt. Bitte später erneut versuchen.");
                }
                default -> throw ApiProblem.badGateway("SEC EDGAR antwortet mit HTTP " + response.statusCode() + ".");
            };
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw ApiProblem.badGateway("Der Abruf bei SEC EDGAR wurde unterbrochen.");
        } catch (IOException exception) {
            throw ApiProblem.badGateway("Die Antwort von SEC EDGAR konnte nicht gelesen werden.");
        }
    }

    private synchronized void reserveRequest() throws InterruptedException {
        if (Instant.now().isBefore(pausedUntil)) throw ApiProblem.tooManyRequests("SEC EDGAR hat den Abruf vorübergehend begrenzt. Bitte später erneut versuchen.");
        long remaining = Duration.ofMillis(150).toNanos() - (System.nanoTime() - lastRequest);
        if (lastRequest != 0 && remaining > 0) Thread.sleep(Duration.ofNanos(remaining));
        lastRequest = System.nanoTime();
    }

    @PreDestroy
    void stop() {
        http.shutdownNow();
    }

    record CompanyReports(String name, List<FundamentalsInput> periods) {}
}
