package de.stockify.market;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static de.stockify.market.MarketModels.*;

@ApplicationScoped
class FundamentalsImport {
    private static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(15);
    private static final int MAX_PREVIEWS = 100;
    private final Map<String, CachedPreview> previews = new LinkedHashMap<>();
    private final CatalogStore catalog;
    private final FundamentalsStore store;
    private final SecEdgarClient sec;
    private final EodhdClient eodhd;
    private final String eodhdToken;

    @Inject
    FundamentalsImport(CatalogStore catalog, FundamentalsStore store, SecEdgarClient sec, EodhdClient eodhd,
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
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String source;
        String issuer;
        List<FundamentalsInput> periods;
        if (request.provider == Provider.SEC) {
            String cik = request.cik == null || request.cik.isBlank() ? sec.lookup(usTicker(profile)) : SecEdgarClient.cik(request.cik);
            var company = sec.reports(cik, today);
            source = "SEC." + cik;
            issuer = company.name();
            periods = company.periods();
        } else {
            if (eodhdToken.isEmpty() || profile.providerSymbol() == null) {
                throw ApiProblem.conflict("Für EODHD sind ein API-Token und ein gespeichertes EODHD-Symbol erforderlich.");
            }
            var mapping = MarketSync.providerMapping(profile.providerSymbol(), profile.quoteCurrency(), true);
            source = mapping.source();
            issuer = profile.issuer() == null ? profile.instrument().name() : profile.issuer();
            try {
                periods = eodhd.fundamentals(eodhdToken, mapping, today);
            } catch (EodhdClient.ProviderError error) {
                throw switch (error.code()) {
                    case "ACCESS_DENIED" -> ApiProblem.conflict("EODHD verweigert den Zugriff. Prüfe den API-Token und den Zugang zu Fundamentaldaten.");
                    case "SYMBOL_NOT_FOUND" -> ApiProblem.notFound("EODHD kennt das gespeicherte Symbol nicht.");
                    case "RATE_LIMITED" -> ApiProblem.tooManyRequests("Das EODHD-Abruflimit ist erreicht. Bitte später erneut versuchen.");
                    default -> ApiProblem.badGateway("Der Abruf der EODHD-Unternehmensberichte ist fehlgeschlagen.");
                };
            }
        }
        if (periods.isEmpty()) throw ApiProblem.notFound("Die Quelle hat für dieses Instrument keine importierbaren Berichtsperioden geliefert.");
        periods = periods.stream().sorted(Comparator.comparing(FundamentalsInput::periodEnd).reversed()
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency)).toList();
        var preview = new ImportPreview(UUID.randomUUID().toString(), source, issuer, periods);
        remember(new CachedPreview(profile, preview, Instant.now().plus(PREVIEW_LIFETIME)));
        return preview;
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

    private CatalogStore.Profile stockProfile(String id) {
        var profile = catalog.profile(id);
        if (profile.instrument().kind() != InstrumentKind.STOCK) throw ApiProblem.badRequest("Unternehmensberichte gibt es nur für Aktien.");
        return profile;
    }

    private static String usTicker(CatalogStore.Profile profile) {
        if (profile.instrument().isin() != null && profile.instrument().isin().startsWith("US")) {
            String providerSymbol = profile.providerSymbol();
            if (providerSymbol != null && providerSymbol.endsWith(".US")) return providerSymbol.substring(0, providerSymbol.length() - 3);
            String symbol = profile.instrument().symbol();
            if (symbol != null && !symbol.isBlank()) return symbol;
        }
        throw ApiProblem.badRequest("Gib die SEC-CIK des Unternehmens ein. Die automatische Suche benötigt eine US-ISIN und einen Ticker.");
    }

    private static InstrumentIdentity identity(CatalogStore.Profile profile) {
        var instrument = profile.instrument();
        return new InstrumentIdentity(instrument.id(), instrument.isin(), instrument.symbol(), instrument.name(), profile.issuer(), profile.providerSymbol());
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
    private record InstrumentIdentity(String id, String isin, String symbol, String name, String issuer, String providerSymbol) {}
    private record CachedPreview(CatalogStore.Profile profile, ImportPreview preview, Instant expiresAt) {}
}
