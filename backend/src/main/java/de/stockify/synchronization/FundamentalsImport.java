package de.stockify.synchronization;

import de.stockify.catalog.CatalogService;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.SecIdentifier;
import de.stockify.fundamentals.FundamentalsStore;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import static de.stockify.marketdata.MarketModels.*;

@ApplicationScoped
class FundamentalsImport {
    private static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(15);
    private static final int MAX_PREVIEWS = 100;
    private final Map<String, CachedPreview> previews = new LinkedHashMap<>();
    private final CatalogService catalog;
    private final FundamentalsStore store;
    private final SecEdgarClient sec;
    private final EodhdClient eodhd;
    private final String eodhdToken;

    @Inject
    FundamentalsImport(CatalogService catalog, FundamentalsStore store, SecEdgarClient sec, EodhdClient eodhd,
                       @ConfigProperty(name = "stockify.market.eodhd-token") Optional<String> eodhdToken) {
        this.catalog = catalog;
        this.store = store;
        this.sec = sec;
        this.eodhd = eodhd;
        this.eodhdToken = eodhdToken.orElse("").strip();
    }

    ImportPreview preview(String id, ImportRequest request) {
        if (request == null || request.provider == null) throw ApiProblem.badRequest("Bitte eine Datenquelle auswählen.");
        var profile = stockProfile(id);
        Download download;
        try {
            download = download(profile, request.provider, request.cik, new HashMap<>());
        } catch (EodhdClient.ProviderError error) {
            throw switch (error.code()) {
                case "ACCESS_DENIED" -> ApiProblem.conflict("EODHD verweigert den Zugriff. Prüfe den API-Token und den Zugang zu Fundamentaldaten.");
                case "SYMBOL_NOT_FOUND" -> ApiProblem.notFound("EODHD kennt das gespeicherte Symbol nicht.");
                case "RATE_LIMITED", "MINUTE_LIMIT" -> ApiProblem.tooManyRequests(error.getMessage());
                default -> ApiProblem.badGateway("Der Abruf der EODHD-Unternehmensberichte ist fehlgeschlagen.");
            };
        }
        if (download.periods.isEmpty()) throw ApiProblem.notFound("Die Quelle hat für dieses Instrument keine importierbaren Berichtsperioden geliefert.");
        var periods = download.periods.stream().sorted(Comparator.comparing(FundamentalsInput::periodEnd).reversed()
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency)).toList();
        var preview = new ImportPreview(UUID.randomUUID().toString(), download.source, download.issuer, periods);
        remember(new CachedPreview(profile, preview, Instant.now().plus(PREVIEW_LIFETIME)));
        return preview;
    }

    boolean secEnabled() {
        return sec.enabled();
    }

    java.util.OptionalInt importReports(FeedRepository.MarketData instrument, Provider provider, Map<String, SecEdgarClient.CompanyReports> companies) {
        var profile = stockProfile(instrument.id());
        if (provider == Provider.SEC && (!java.util.Objects.equals(instrument.isin(), profile.instrument().isin())
                || !instrument.symbol().equals(profile.instrument().symbol())
                || (profile.secCik() != null && !profile.secCik().equals(instrument.secCik())))) {
            throw ApiProblem.conflict("Die Zuordnung wurde seit dem Start geändert. Bitte den Abruf erneut starten.");
        }
        var download = download(profile, provider, instrument.secCik(), companies);
        if (download.periods.isEmpty()) return java.util.OptionalInt.empty();
        var result = store.importPeriods(instrument.id(), new FundamentalsBatchInput(download.source, download.periods));
        return java.util.OptionalInt.of(result.upserted());
    }

    private Download download(CatalogService.Profile profile, Provider provider, String cik, Map<String, SecEdgarClient.CompanyReports> companies) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (provider == Provider.SEC) {
            if (profile.pendingSecCik() != null)
                throw ApiProblem.conflict("Bitte bestätige oder korrigiere zuerst die mehrfach verwendete SEC-CIK in den Stammdaten.");
            String ticker = usTicker(profile.instrument().isin(), profile.instrument().symbol(), profile.providerSymbol());
            String identifier = cik == null || cik.isBlank() ? profile.secCik() : cik;
            String companyId = identifier == null ? lookupCik(ticker) : SecIdentifier.cik(identifier);
            if (profile.secCik() != null && !profile.secCik().equals(companyId)) {
                throw ApiProblem.conflict("Die SEC-CIK passt nicht zum gespeicherten Unternehmen. Prüfe die Unternehmensstammdaten.");
            }
            var company = companies.computeIfAbsent(companyId, key -> sec.reports(key, today));
            return new Download("SEC." + companyId, company.name(), company.periods());
        }
        if (eodhdToken.isEmpty() || profile.providerSymbol() == null) {
            throw ApiProblem.conflict("Für EODHD sind ein API-Token und ein gespeichertes EODHD-Symbol erforderlich.");
        }
        var mapping = FeedMapping.of(profile.providerSymbol(), profile.quoteCurrency(), true);
        String issuer = profile.issuer() == null ? profile.instrument().name() : profile.issuer();
        return new Download(mapping.source(), issuer, eodhd.fundamentals(eodhdToken, mapping, today));
    }

    FundamentalsBatchResult save(String id, ImportSelection request) {
        if (request == null || request.previewId == null || request.periods == null || request.periods.isEmpty()) {
            throw ApiProblem.badRequest("Bitte mindestens einen Bericht zum Speichern auswählen.");
        }
        var cached = find(request.previewId);
        var profile = stockProfile(id);
        if (cached == null || !identity(cached.profile).equals(identity(profile))) {
            throw ApiProblem.conflict("Die Vorschau ist abgelaufen oder das Instrument wurde geändert. Bitte lade die Berichte erneut.");
        }
        var keys = new HashSet<>(request.periods);
        var periods = cached.preview.periods.stream().filter(period -> keys.contains(PeriodKey.from(period))).toList();
        if (periods.size() != keys.size()) throw ApiProblem.badRequest("Die Auswahl enthält Berichte, die in der Vorschau fehlen.");
        return store.importPeriods(id, new FundamentalsBatchInput(cached.preview.source, periods));
    }

    private CatalogService.Profile stockProfile(String id) {
        var profile = catalog.profile(id);
        if (profile.instrument().kind() != InstrumentKind.STOCK) throw ApiProblem.badRequest("Unternehmensberichte gibt es nur für Aktien.");
        return profile;
    }

    static String usTicker(String isin, String symbol, String providerSymbol) {
        if (isin != null && isin.startsWith("US")) {
            if (providerSymbol != null && providerSymbol.endsWith(".US")) return providerSymbol.substring(0, providerSymbol.length() - 3);
            if (symbol != null && !symbol.isBlank()) return symbol;
        }
        return null;
    }

    private String lookupCik(String ticker) {
        if (ticker == null) throw ApiProblem.badRequest("Gib die SEC-CIK des Unternehmens ein. Die automatische Suche benötigt eine US-ISIN und einen Ticker.");
        return sec.lookup(ticker);
    }

    private static InstrumentIdentity identity(CatalogService.Profile profile) {
        var instrument = profile.instrument();
        return new InstrumentIdentity(instrument.id(), instrument.isin(), instrument.symbol(), instrument.name(), profile.issuerId(), profile.issuer(), profile.providerSymbol(), profile.secCik(), profile.pendingSecCik());
    }

    private synchronized void remember(CachedPreview cached) {
        prune();
        if (previews.size() >= MAX_PREVIEWS) previews.remove(previews.keySet().iterator().next());
        previews.put(cached.preview.previewId, cached);
    }

    private synchronized CachedPreview find(String id) {
        prune();
        return previews.get(id);
    }

    private void prune() {
        Instant now = Instant.now();
        previews.values().removeIf(preview -> !now.isBefore(preview.expiresAt));
    }

    enum Provider { SEC, EODHD }
    record ImportRequest(Provider provider, String cik) {}
    record ImportPreview(String previewId, String source, String issuer, List<FundamentalsInput> periods) {}
    record ImportSelection(String previewId, List<PeriodKey> periods) {}
    record PeriodKey(int fiscalYear, FiscalPeriod fiscalPeriod, String currency) {
        static PeriodKey from(FundamentalsInput period) {
            return new PeriodKey(period.fiscalYear(), period.fiscalPeriod(), period.currency());
        }
    }
    private record InstrumentIdentity(String id, String isin, String symbol, String name, UUID issuerId, String issuer, String providerSymbol, String secCik, String pendingSecCik) {}
    private record Download(String source, String issuer, List<FundamentalsInput> periods) {}
    private record CachedPreview(CatalogService.Profile profile, ImportPreview preview, Instant expiresAt) {}
}
