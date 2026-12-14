package de.stockify.synchronization;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class SecEdgarClient implements ReportProvider {
    private static final URI DATA = URI.create("https://data.sec.gov/");
    private static final URI TICKERS = URI.create("https://www.sec.gov/files/company_tickers.json");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final long MAX_RESPONSE_BYTES = 32L * 1024 * 1024;
    private final ProviderHttp http;
    private final ObjectReader json;
    private final String contact;
    private Map<String, String> tickers = Map.of();
    private Instant tickersExpire = Instant.EPOCH;
    private long lastRequest;
    private volatile Instant pausedUntil = Instant.EPOCH;

    @Inject
    SecEdgarClient(ObjectMapper mapper, ProviderHttp http, @ConfigProperty(name = "stockify.market.sec-contact") Optional<String> contact) {
        this.http = http;
        this.json = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.contact = contact.orElse("").strip();
    }

    @Override
    public ProviderId source() {
        return ProviderId.SEC;
    }

    @Override
    public boolean enabled() {
        return contact.matches("[!-~]+@[!-~]+\\.[!-~]+");
    }

    synchronized String lookup(String symbol) {
        if (Instant.now().isAfter(tickersExpire)) {
            Map<String, String> directory = new HashMap<>();
            for (JsonNode company : request(TICKERS)) {
                String ticker = company.path("ticker").asText();
                String cik = company.path("cik_str").asText();
                if (!ticker.isBlank() && cik.matches("[0-9]{1,10}")) directory.put(tickerKey(ticker), SecIdentifier.cik(cik));
            }
            if (directory.isEmpty()) throw ApiProblem.badGateway("Das SEC-Tickerverzeichnis ist leer.");
            tickers = Map.copyOf(directory);
            tickersExpire = Instant.now().plus(Duration.ofDays(1));
        }
        String result = tickers.get(tickerKey(symbol));
        if (result == null) throw ApiProblem.notFound("Kein SEC-Eintrag für diesen Ticker gefunden. Gib die CIK des Unternehmens ein.");
        return result;
    }

    private String lookupCik(String ticker) {
        if (ticker == null) throw ApiProblem.badRequest("Gib die SEC-CIK des Unternehmens ein. Die automatische Suche benötigt eine US-ISIN und einen Ticker.");
        return lookup(ticker);
    }

    @Override
    public Download reports(Profile profile, String cik, LocalDate through, Map<String, Download> cache) {
        var instrument = profile.instrument();
        String ticker = SecIdentifier.usTicker(instrument.isin(), instrument.symbol(), profile.providerSymbol());
        String identifier = cik == null || cik.isBlank() ? profile.secCik() : cik;
        String companyId = identifier == null ? lookupCik(ticker) : SecIdentifier.cik(identifier);
        if (profile.secCik() != null && !profile.secCik().equals(companyId)) {
            throw ApiProblem.conflict("Die SEC-CIK passt nicht zum gespeicherten Unternehmen. Prüfe die Unternehmensstammdaten.");
        }
        return cache.computeIfAbsent("SEC." + companyId, key -> fetchCompany(companyId, through));
    }

    private Download fetchCompany(String cik, LocalDate today) {
        String company = "CIK" + SecIdentifier.cik(cik) + ".json";
        JsonNode submissions = request(DATA.resolve("submissions/" + company));
        JsonNode facts = request(DATA.resolve("api/xbrl/companyfacts/" + company));
        if (!submissions.path("filings").path("recent").isObject() || !facts.path("facts").isObject()) {
            throw ApiProblem.badGateway("Die SEC hat keine verwertbaren Berichtsdaten geliefert.");
        }
        return new Download("SEC." + cik, facts.path("entityName").asText(submissions.path("name").asText()),
                SecEdgarReports.parse(submissions.path("filings").path("recent"), facts.path("facts"), today));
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
            var response = http.send(source(), request, MAX_RESPONSE_BYTES);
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
}
