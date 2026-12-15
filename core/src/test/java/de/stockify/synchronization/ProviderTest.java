package de.stockify.synchronization;

import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.marketdata.MarketModels.PriceInput;
import de.stockify.marketdata.PriceRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.marketdata.MarketModels.InstrumentKind.STOCK;
import static org.junit.jupiter.api.Assertions.*;

class ProviderTest {
    @Test
    void reportProvidersAreResolvedByIdAndDuplicatesAreRejected() {
        var sec = new Reports(ProviderId.SEC);
        var eodhd = new Reports(ProviderId.EODHD);
        var registry = new ReportProviders(List.of(eodhd, sec));
        assertSame(sec, registry.get(ProviderId.SEC));
        assertSame(eodhd, registry.get(ProviderId.EODHD));
        assertThrows(IllegalStateException.class, () -> new ReportProviders(List.of(sec, sec)));
    }

    @Test
    void priceSyncUsesTheSelectedCatalogMappingAndTheInjectedProvider() {
        var instrument = new FeedRepository.MarketData("test", "Test", "TEST", "US0000000001", STOCK, "TEST.US",
                "USD", false, null, null, null, null, null, false, null);
        var provider = new PriceProvider() {
            @Override public ProviderId source() { return ProviderId.EODHD; }
            @Override public boolean enabled() { return true; }
            @Override public List<PriceInput> prices(FeedMapping mapping, LocalDate from, LocalDate to) {
                assertEquals(new FeedMapping("TEST.US", "USD", false), mapping);
                assertEquals(to.minusDays(364), from);
                return List.of();
            }
        };
        var prices = new PriceRepository(null) {
            @Override public LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) {
                assertEquals("EODHD.TEST.US", source);
                return null;
            }
        };
        var status = new InstrumentSyncStatus(null) {
            private final UUID execution = UUID.randomUUID();
            @Override UUID start(String id, MarketSync.Range range, Instant started) { return execution; }
            @Override void finish(String id, UUID key, MarketSync.Run run) {
                assertEquals(execution, key);
                assertEquals(MarketSync.State.NO_DATA, run.state());
            }
        };
        var sync = new MarketSync(null, prices, provider, null, null, status, MarketDataClientTest.direct());
        assertEquals(MarketSync.State.NO_DATA, sync.runPrices(instrument, false, null).state());
    }

    private record Reports(ProviderId source) implements ReportProvider {
        @Override public boolean enabled() { return true; }
        @Override public Download reports(Profile profile, String cik, LocalDate through, Map<String, Download> cache) {
            throw new AssertionError("Resolving a provider should not trigger a download.");
        }
    }
}
