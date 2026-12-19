package de.stockify.synchronization;

import de.stockify.catalog.CatalogService;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.fundamentals.FundamentalsStore;
import de.stockify.shared.ApiProblem;
import de.stockify.synchronization.ReportProvider.Download;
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
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

import static de.stockify.marketdata.MarketModels.*;

@ApplicationScoped
class FundamentalsImport {
    private static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(15);
    private static final int MAX_PREVIEWS = 100;
    private final Map<String, CachedPreview> previews = new LinkedHashMap<>();
    private final CatalogService catalog;
    private final FundamentalsStore store;
    private final ReportProviders providers;
    private final MarketDataClient remote;

    @Inject
    FundamentalsImport(CatalogService catalog, FundamentalsStore store, ReportProviders providers, MarketDataClient remote) {
        this.remote = remote;
        this.catalog = catalog;
        this.store = store;
        this.providers = providers;
    }

    ImportPreview preview(String id, ImportRequest request) {
        if (request == null || request.provider == null) throw ApiProblem.badRequest("Bitte eine Datenquelle auswählen.");
        var profile = stockProfile(id);
        var source = SyncSource.resolve(request.source, remote.enabled());
        Download download;
        try {
            download = download(source, profile, request.provider, request.cik, LocalDate.now(ZoneOffset.UTC), new HashMap<>());
        } catch (ProviderError error) {
            if (source == SyncSource.MARKET_DATA) throw ApiProblem.badGateway(error.getMessage());
            throw switch (error.code()) {
                case "ACCESS_DENIED" -> ApiProblem.conflict("EODHD verweigert den Zugriff. Prüfe den API-Token und den Zugang zu Fundamentaldaten.");
                case "SYMBOL_NOT_FOUND" -> ApiProblem.notFound("EODHD kennt das gespeicherte Symbol nicht.");
                case "RATE_LIMITED", "MINUTE_LIMIT" -> ApiProblem.tooManyRequests(error.getMessage());
                default -> ApiProblem.badGateway("Der Abruf der EODHD-Unternehmensberichte ist fehlgeschlagen.");
            };
        }
        if (download.periods().isEmpty()) throw ApiProblem.notFound("Die Quelle hat für dieses Instrument keine importierbaren Berichtsperioden geliefert.");
        var periods = download.periods().stream().sorted(Comparator.comparing(FundamentalsInput::periodEnd).reversed()
                .thenComparing(FundamentalsInput::fiscalPeriod).thenComparing(FundamentalsInput::currency)).toList();
        var preview = new ImportPreview(UUID.randomUUID().toString(), download.source(), download.issuer(), periods);
        remember(new CachedPreview(profile, preview, Instant.now().plus(PREVIEW_LIFETIME)));
        return preview;
    }

    boolean secEnabled() {
        return providers.get(ProviderId.SEC).enabled();
    }

    OptionalInt importReports(SyncSource source, FeedRepository.MarketData instrument, ProviderId provider, Map<String, Download> companies) {
        var profile = stockProfile(instrument.id());
        if (provider == ProviderId.EODHD && (!Objects.equals(instrument.providerSymbol(), profile.providerSymbol())
                || !Objects.equals(instrument.providerCurrency(), profile.quoteCurrency()))) {
            throw ApiProblem.conflict("Die Anbieterzuordnung wurde seit dem Start geändert.");
        }
        if (provider == ProviderId.SEC && (!Objects.equals(instrument.isin(), profile.instrument().isin())
                || !instrument.symbol().equals(profile.instrument().symbol())
                || (profile.secCik() != null && !profile.secCik().equals(instrument.secCik())))) {
            throw ApiProblem.conflict("Die Zuordnung wurde seit dem Start geändert. Bitte den Abruf erneut starten.");
        }
        return saveDownload(instrument.id(), download(source, profile, provider, instrument.secCik(), LocalDate.now(ZoneOffset.UTC), companies));
    }

    int syncReports(SyncSource source, String id, ProviderId provider, FeedMapping mapping, LocalDate through) {
        var profile = stockProfile(id);
        if (!mapping.symbol().equals(profile.providerSymbol()) || !mapping.currency().equals(profile.quoteCurrency())) {
            throw new ProviderError("MAPPING_CHANGED", "Die Anbieterzuordnung wurde während des Abrufs geändert.");
        }
        var download = download(source, profile, provider, null, through, new HashMap<>());
        return saveDownload(id, download).orElse(0);
    }

    private OptionalInt saveDownload(String id, Download download) {
        if (download.periods().isEmpty()) return OptionalInt.empty();
        var input = new FundamentalsBatchInput(download.source(), download.periods());
        return OptionalInt.of(store.importPeriods(id, input).upserted());
    }

    private Download download(SyncSource source, CatalogService.Profile profile, ProviderId provider, String cik, LocalDate through, Map<String, Download> companies) {
        if (source == SyncSource.MARKET_DATA) return MarketDataReader.reports(remote, profile, provider, cik, through);
        return providers.get(provider).reports(profile, cik, through, companies);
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

    private static InstrumentIdentity identity(CatalogService.Profile profile) {
        var instrument = profile.instrument();
        return new InstrumentIdentity(instrument.id(), instrument.isin(), instrument.symbol(), instrument.name(),
                profile.issuerId(), profile.issuer(), profile.providerSymbol(), profile.secCik());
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

    record ImportRequest(ProviderId provider, String cik, SyncSource source) {}
    record ImportPreview(String previewId, String source, String issuer, List<FundamentalsInput> periods) {}
    record ImportSelection(String previewId, List<PeriodKey> periods) {}
    record PeriodKey(int fiscalYear, FiscalPeriod fiscalPeriod, String currency) {
        static PeriodKey from(FundamentalsInput period) {
            return new PeriodKey(period.fiscalYear(), period.fiscalPeriod(), period.currency());
        }
    }
    private record InstrumentIdentity(String id, String isin, String symbol, String name, UUID issuerId, String issuer, String providerSymbol, String secCik) {}
    private record CachedPreview(CatalogService.Profile profile, ImportPreview preview, Instant expiresAt) {}
}
