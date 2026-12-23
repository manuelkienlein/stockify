package de.stockify.synchronization;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.catalog.CatalogService;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.InstrumentRepository;
import de.stockify.marketdata.MarketEventsService;
import de.stockify.marketdata.MarketModels.*;
import de.stockify.marketdata.PriceRepository;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class MarketDataClientTest {
    private static final String ISIN = "US0231351067";
    private static final MarketDataClient.Key KEY = new MarketDataClient.Key(ISIN, null);
    private static final String ENDPOINT = "http://market-data:8080";
    private static final FeedMapping MAPPING = new FeedMapping("AMZN.US","USD",false);
    private static final LocalDate DATE = LocalDate.parse("2026-01-02");
    private static final String PRICE = """
            {"isin":"US0231351067","listingId":12,"currency":"USD","provider":"EODHD","providerSymbol":"AMZN.US","date":"2026-01-02",
             "close":"12.123456789012345678","volume":"0","sourceUpdatedAt":"2026-01-02T18:00:00Z","updatedAt":"2026-01-02T22:00:00Z"}
            """;
    private static final String BITCOIN = PRICE.replace("\"isin\":\"US0231351067\"", "\"assetCode\":\"BTC\"")
            .replace("AMZN.US", "BTC-USD.CC");
    private static final FeedMapping BTC_EUR = FeedMapping.of("BTC-EUR.CC", "EUR", false);
    private final Transport http = new Transport();
    private final MarketDataClient client = configured(ENDPOINT, "test-key");

    static MarketDataClient direct() {
        return new MarketDataClient(null,new ObjectMapper(),Optional.empty(),Optional.empty(),Optional.empty());
    }

    private MarketDataClient configured(String base, String key) {
        return new MarketDataClient(http, new ObjectMapper(), Optional.of(base), Optional.of(key), Optional.empty());
    }

    @AfterEach
    void close() {
        http.stop();
    }

    @Test
    void directAccessIsDefaultAndPartialConfigurationFailsClosed() {
        assertFalse(direct().enabled());
        assertTrue(client.enabled());
        assertEquals(ENDPOINT + "/api/", configured(ENDPOINT+"/api/", "key").endpoint());
        assertEquals("https://svc.test/md/api/", configured("https://svc.test/md/", "key").endpoint());
        assertThrows(IllegalArgumentException.class, () -> configured(ENDPOINT + "/api/v1/", "key"));
        assertThrows(IllegalArgumentException.class, () -> configured(ENDPOINT,""));
        assertThrows(IllegalArgumentException.class, () -> configured("", "secret"));
        assertThrows(IllegalArgumentException.class, () -> configured(ENDPOINT, "Bearer secret"));
        for (String invalid : List.of("file:///data","http://user:pass@svc","https://svc/?key=secret","svc","http://svc/#fragment")) {
            assertThrows(IllegalArgumentException.class, () -> configured(invalid,"key"));
        }
    }

    @Test
    void configuredClientBypassesDirectProviderAndPreservesPriceRevision() {
        String recent = PRICE.replace(DATE.toString(), LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1).toString());
        http.json("[" + recent + "]");
        http.json("""
                [{"isin":"US0231351067","exDate":"2021-05-04","newUnits":2,"oldUnits":1,"provider":"EODHD"}]
                """);
        var events = new MarketEventsService(null) {
            @Override public Changes register(ActionInput action, UUID userId) {
                assertNull(userId);
                assertEquals("amzn", action.instrumentId());
                assertEquals(BigDecimal.valueOf(2), action.newUnits());
                return new Changes(1);
            }
        };
        var prices = new PriceRepository(null) {
            @Override public LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) { return null; }
            @Override public PriceBatchResult importRevisions(String id, PriceBatchInput batch, Map<LocalDate,Instant> times) {
                assertEquals("EODHD.AMZN.US", batch.source());
                assertEquals(1, batch.prices().size());
                assertEquals(new BigDecimal("12.123456789012345678"), batch.prices().getFirst().close());
                assertEquals(batch.prices().getFirst().date().atTime(18,0).toInstant(java.time.ZoneOffset.UTC),
                        times.get(batch.prices().getFirst().date()));
                return new PriceBatchResult(1);
            }
        };
        var status = new InstrumentSyncStatus(null) {
            @Override UUID start(String id, MarketSync.Range range, Instant started) { return UUID.randomUUID(); }
            @Override void finish(String id, UUID key, MarketSync.Run run) {}
        };
        var instrument = new FeedRepository.MarketData("amzn", "Amazon", "AMZN", ISIN, InstrumentKind.STOCK,
                "AMZN.US", "USD", false, null, null, null, null, null, false, null);
        var sync = new MarketSync(null, prices, null, null, null, status, client,
                new MarketDataImport(null, null, prices, events));
        assertTrue(sync.pricesEnabled());
        var run = sync.runPrices(instrument, false, null, null);
        assertFalse(http.paths.getFirst().contains("providerSymbol="));
        assertEquals(1, run.pricesUpserted());
        assertEquals(1, run.splitsUpserted());
        http.replies.add(new Reply(401,"text/plain","secret"));
        assertEquals("MARKET_DATA_AUTH", sync.runPrices(instrument, false, null, null).failure().code());
        assertEquals(3, http.paths.size());
    }

    @Test
    void priceLookupWithoutLocalMappingReadsOnlyOneStoredSeriesAndDistinguishesUnchangedFromEmpty() {
        var date = LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
        var quote = PRICE.replace(DATE.toString(), date.toString());
        http.json("[" + quote + "]");
        http.json("[]");
        http.json("[]");
        http.json("[]");
        http.json("[]");
        http.json("[]");
        var prices = new PriceRepository(null) {
            @Override public PriceBatchResult importRevisions(String id, PriceBatchInput batch, Map<LocalDate,Instant> times) {
                assertEquals("amzn", id);
                assertEquals("EODHD.AMZN.US", batch.source());
                assertEquals("USD", batch.currency());
                assertEquals(date, batch.prices().getFirst().date());
                assertTrue(times.containsKey(date));
                return new PriceBatchResult(0);
            }
        };
        var status = new InstrumentSyncStatus(null) {
            @Override UUID start(String id, MarketSync.Range range, Instant started) { return UUID.randomUUID(); }
            @Override void finish(String id, UUID key, MarketSync.Run run) {}
        };
        var instrument = new FeedRepository.MarketData("amzn", "Amazon", "AMZN", ISIN, InstrumentKind.STOCK,
                null, null, false, null, null, null, null, null, false, null);
        var sync = new MarketSync(null, prices, null, null, null, status, client,
                new MarketDataImport(null, null, prices, null));
        var unchanged = sync.runPrices(instrument, false, null, null);
        assertEquals(MarketSync.State.SUCCESS, unchanged.state());
        assertEquals(0, unchanged.pricesUpserted());
        assertEquals(date, unchanged.latestPriceDate());
        assertEquals(MarketSync.State.NO_DATA, sync.runPrices(instrument, false, null, null).state());
        assertEquals(MarketSync.State.NO_DATA, sync.runPrices(instrument, false, null, null).state());
        assertEquals(6, http.paths.size());
        for (int i = 0; i < 6; i += 2) {
            assertTrue(http.paths.get(i).startsWith("/api/prices?isin=" + ISIN + "&"));
            assertTrue(http.paths.get(i + 1).startsWith("/api/splits?isin=" + ISIN + "&"));
        }
    }

    @Test
    void editorUsesIsinWithoutAnEnabledFeedAndDirectOnlyOnExplicitRequest() {
        var instruments = new InstrumentRepository(null) {
            @Override public Instrument instrument(String id) {
                return new Instrument(id, ISIN, "AMZN", "Amazon", InstrumentKind.STOCK, "USD", null, null,
                        null, null, null, null, null, null, null, null);
            }
        };
        var feeds = new FeedRepository(null) {
            FeedMapping saved;
            @Override public FeedMapping mapping(String id, boolean scheduledOnly) {
                assertFalse(scheduledOnly);
                return saved;
            }
        };
        var status = new InstrumentSyncStatus(null) {
            @Override UUID start(String id, MarketSync.Range range, Instant started) { return UUID.randomUUID(); }
            @Override void finish(String id, UUID key, MarketSync.Run run) {}
            @Override MarketSync.Run latest(String id) { return null; }
        };
        var events = new MarketEventsService(null) {
            @Override public Changes register(ActionInput action, UUID userId) { return new Changes(0); }
        };
        var prices = new PriceRepository(null) {
            @Override public LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) { return null; }
            @Override public PriceBatchResult importDirect(String id, PriceBatchInput batch) {
                assertEquals("EODHD.AMZN.US", batch.source());
                return new PriceBatchResult(1);
            }
        };
        var provider = new PriceProvider() {
            int calls;
            @Override public boolean enabled() { return true; }
            @Override public ProviderId source() { return ProviderId.EODHD; }
            @Override public List<PriceInput> prices(FeedMapping mapping, LocalDate from, LocalDate to) {
                calls++;
                assertEquals(MAPPING, mapping);
                return List.of(new PriceInput(DATE, null, null, null, BigDecimal.TEN, null));
            }
            @Override public List<MarketEventsService.ActionInput> splits(String id, FeedMapping mapping, LocalDate through) {
                calls++;
                return List.of();
            }
        };
        var sec = new SecEdgarClient(new ObjectMapper(), null, Optional.empty());
        var reports = new FundamentalsImport(null, null, new ReportProviders(List.of(sec)), client);
        var sync = new MarketSync(feeds, prices, provider, instruments, reports, status, client,
                new MarketDataImport(null, null, prices, events));
        assertTrue(sync.status("amzn").marketDataEligible());
        assertFalse(sync.status("amzn").secConfigured());
        assertNull(sync.status("amzn").symbol());
        var direct = new MarketSync.Request(DATE, DATE, false, SyncSource.DIRECT);
        assertEquals(409, assertThrows(ApiProblem.class, () -> sync.runConfigured("amzn", direct)).status());
        http.json("[]");
        http.json("""
                [{"isin":"US0231351067","exDate":"2021-05-04","newUnits":2,"oldUnits":1,"provider":"EODHD"}]
                """);
        var empty = sync.runConfigured("amzn", null);
        assertEquals(MarketSync.State.NO_DATA, empty.state());
        assertNull(empty.latestPriceDate());
        feeds.saved = MAPPING;
        http.replies.add(new Reply(503, "text/plain", "down"));
        assertEquals(MarketSync.State.FAILED, sync.runConfigured("amzn", null).state());
        assertEquals(0, provider.calls);
        var run = sync.runConfigured("amzn", direct);
        assertEquals(MarketSync.State.SUCCESS, run.state());
        assertEquals(1, run.pricesUpserted());
        assertEquals(DATE, run.latestPriceDate());
        assertEquals(2, provider.calls);
        assertEquals(3, http.paths.size());
    }

    @Test
    void splitsAreInstrumentWideAndRejectBadRatiosBeforeWriting() {
        String split = """
                {"isin":"US0231351067","exDate":"2020-05-04","newUnits":1,"oldUnits":10,"provider":"EODHD"}
                """;
        http.json("[" + split + "," + split.replace("EODHD", "MANUAL").replace("2020-", "2019-") + "]");
        var actions = MarketDataReader.splits(client, KEY, "amzn");
        assertEquals(2, actions.size());
        assertEquals("MANUAL", actions.getLast().source());
        var action = actions.getFirst();
        assertEquals("amzn", action.instrumentId());
        assertEquals(LocalDate.parse("2020-05-04"), action.exDate());
        assertEquals(BigDecimal.ONE, action.newUnits());
        assertEquals(BigDecimal.TEN, action.oldUnits());
        assertEquals("EODHD", action.source());
        assertEquals("/api/splits?isin=" + ISIN + "&limit=1000", http.paths.getFirst());
        for (String invalid : List.of(split + "," + split, split.replace("EODHD", "OTHER"),
                split.replace(ISIN, "US0378331005"), split.replace("2020-05-04", "2020-02-31"),
                split.replace(":10,", ":0,"), split.replace(":10,", ":1,"),
                split.replace(":10,", ":1.5,"), split.replace(":10,", ":2147483648,"))) {
            http.json("[" + invalid + "]");
            assertThrows(ProviderError.class, () -> MarketDataReader.splits(client, KEY, "amzn"));
        }
    }

    @Test
    void aStaleDirectFeedDoesNotHideANewerListingForTheSameIsin() {
        var newer = PRICE.replace("AMZN.US", "AMZ.F").replace("USD", "EUR").replace("Id\":12", "Id\":13")
                .replace(DATE.toString(), DATE.plusDays(1).toString());
        http.json("[" + PRICE + "," + newer + "]");
        var quotes = MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE.plusDays(1));
        assertEquals(2, quotes.size());
        assertEquals("EODHD.AMZN.US", quotes.getFirst().batch().source());
        assertEquals("EODHD.AMZ.F", quotes.getLast().batch().source());
        assertEquals("EUR", quotes.getLast().batch().currency());
        assertEquals(DATE.plusDays(1), quotes.getLast().batch().prices().getFirst().date());
        assertFalse(http.paths.getFirst().contains("providerSymbol="));
    }

    @Test
    void priceLookupByIsinRejectsAmbiguousListingsEvenOnDisjointDates() {
        var next = PRICE.replace(DATE.toString(), DATE.plusDays(1).toString());
        for (String other : List.of(next.replace("AMZN.US", "AMZN.F"), next.replace("USD", "EUR"),
                next.replace("\"listingId\":12", "\"listingId\":13"))) {
            http.json("[" + PRICE + "," + other + "]");
            var failure = assertThrows(ProviderError.class,
                    () -> MarketDataReader.prices(client, KEY, null, DATE, DATE.plusDays(1)));
            assertEquals("MARKET_DATA_AMBIGUOUS", failure.code());
        }
    }

    @Test
    void cryptoLookupUsesTheAssetCodeAndRejectsMismatchedAssets() {
        var key = MarketDataClient.Key.forInstrument(InstrumentKind.CRYPTO, null, "btc");
        assertFalse(MarketDataClient.Key.forInstrument(InstrumentKind.STOCK, null, "BTC").valid());
        http.json("[" + BITCOIN + "]");
        var quotes = MarketDataReader.prices(client, key, null, DATE, DATE).getFirst();
        assertEquals("EODHD.BTC-USD.CC", quotes.batch().source());
        assertTrue(http.paths.getFirst().startsWith("/api/prices?assetCode=BTC&"));
        http.json("[" + BITCOIN.replace("BTC", "ETH") + "]");
        assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, key, null, DATE, DATE));
    }

    @Test
    void aRecentEuroQuoteDoesNotShortenTheFirstDollarImportForBitcoin() {
        var today = LocalDate.now(java.time.ZoneOffset.UTC);
        var older = today.minusDays(300);
        http.json("[]");
        http.json("[" + BITCOIN.replace(DATE.toString(), older.toString()) + "," + BITCOIN.replace(DATE.toString(), today.toString()) + "]");
        var prices = new PriceRepository(null) {
            @Override public LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) {
                return today.minusDays(2);
            }
            @Override public PriceBatchResult importRevisions(String id, PriceBatchInput batch, Map<LocalDate,Instant> times) {
                assertEquals("tr-btc", id);
                assertEquals("EODHD.BTC-USD.CC", batch.source());
                assertEquals("USD", batch.currency());
                assertEquals(List.of(older, today), batch.prices().stream().map(PriceInput::date).toList());
                assertEquals(2, times.size());
                return new PriceBatchResult(2);
            }
        };
        var status = new InstrumentSyncStatus(null) {
            @Override UUID start(String id, MarketSync.Range range, Instant started) { return UUID.randomUUID(); }
            @Override void finish(String id, UUID key, MarketSync.Run run) {}
        };
        var instrument = new FeedRepository.MarketData("tr-btc", "Bitcoin", "BTC", null, InstrumentKind.CRYPTO,
                BTC_EUR.symbol(), BTC_EUR.currency(), false, null, today.minusDays(2), null, null, null, false, null);
        var result = new MarketSync(null, prices, null, null, null, status, client,
                new MarketDataImport(null, null, prices, null)).runPrices(instrument, false, null, null);
        assertEquals(MarketSync.State.SUCCESS, result.state());
        assertEquals(2, result.pricesUpserted());
        assertEquals(today.minusDays(364), result.from());
        assertEquals(2, http.paths.size());
        assertTrue(http.paths.getFirst().contains("&provider=EODHD&providerSymbol=BTC-EUR.CC&"));
        assertTrue(http.paths.getLast().contains("&provider=EODHD&from="));
    }

    @Test
    void coinSelectionPrefersTheConfiguredSeriesAndNeverMixesListings() {
        var key = MarketDataClient.Key.forInstrument(InstrumentKind.CRYPTO, null, "BTC");
        var euro = BITCOIN.replace("USD", "EUR").replace("\"listingId\":12", "\"listingId\":13");
        var pound = BITCOIN.replace("USD", "GBP").replace("\"listingId\":12", "\"listingId\":14");
        http.json("[" + euro + "]");
        var selected = MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE).getFirst().batch();
        assertEquals(BTC_EUR.source(), selected.source());
        assertEquals("EUR", selected.currency());
        assertEquals(1, selected.prices().size());

        http.json("[]");
        http.json("[" + BITCOIN + "," + pound + "]");
        var error = assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE));
        assertEquals("MARKET_DATA_AMBIGUOUS", error.code());
        http.json("[]");
        http.json("[]");
        assertTrue(MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE).isEmpty());
        http.json("[]");
        assertTrue(MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE).isEmpty());
    }

    @Test
    void mixedIdentifiersAndWrongCurrenciesCannotEnterTheFeed() {
        for (String data : List.of(PRICE.replace(ISIN,"US0378331005"), PRICE.replace("USD","?"),
                PRICE.replace("AMZN.US", "???"), PRICE.replace("EODHD", "MANUAL"),
                PRICE.replace("sourceUpdatedAt","legacy"), PRICE.replace("T18:", "T23:"),
                PRICE.replace("2026-01-02","2026-01-03"), PRICE + "," + PRICE)) {
            http.json("[" + data + "]");
            assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE));
        }
    }

    @Test
    void reportPreviewFiltersProviderAndValidatesCik() {
        var input = new InstrumentInput("amzn",ISIN,"AMZN","Amazon",InstrumentKind.STOCK,"USD",null,"US");
        var profile = new Profile(input,null,"Amazon",null,null,null,null,null,null,null,"AMZN.US","USD",true,true,"0001018724",null);
        String report = """
                {"isin":"US0231351067","provider":"SEC","providerSymbol":"0001018724","fiscalYear":2025,"fiscalPeriod":"FY",
                 "currency":"USD","periodEnd":"2025-12-31","periodStart":"2025-01-01","revenue":"125.08"}
                """;
        http.json("[" + report + "]");
        var result = MarketDataReader.reports(client, profile, ProviderId.SEC, null, DATE);
        assertTrue(http.paths.getFirst().contains("&provider=SEC&providerSymbol=0001018724&"));
        assertEquals("SEC.0001018724", result.source());
        assertEquals(1, result.periods().size());
        assertEquals(new BigDecimal("125.08"),result.periods().getFirst().revenue());
        assertThrows(ApiProblem.class, () -> MarketDataReader.reports(client,profile,ProviderId.SEC,"123",DATE));
        assertEquals(1,http.paths.size());
    }

    @Test
    void reportPreviewUsesRemoteByDefaultAndDirectOnlyWhenSelected() {
        var catalog = new CatalogService(null) {
            @Override public Profile profile(String id) {
                var stock = new InstrumentInput(id, ISIN, "AMZN", "Amazon", InstrumentKind.STOCK, "USD", null, "US");
                return new Profile(stock, null, "Amazon", null, null, null, null, null, null, null,
                        "AMZN.US", "USD", false, false, null, null);
            }
        };
        for (var provider : List.of(ProviderId.EODHD, ProviderId.SEC)) {
            var direct = new ReportProvider() {
                int calls;
                @Override public ProviderId source() { return provider; }
                @Override public boolean enabled() { return true; }
                @Override public Download reports(Profile profile, String cik, LocalDate through, Map<String, Download> cache) {
                    calls++;
                    if (provider == ProviderId.SEC) assertEquals("0001018724", cik);
                    return new Download(provider == ProviderId.SEC ? "SEC." + cik : "EODHD.AMZN.US", "Amazon", List.of());
                }
            };
            var imports = new FundamentalsImport(catalog, null, new ReportProviders(List.of(direct)), client);
            var cik = provider == ProviderId.SEC ? "0001018724" : null;
            http.json("[]");
            var request = new FundamentalsImport.ImportRequest(provider, cik, null);
            assertEquals(404, assertThrows(ApiProblem.class, () -> imports.preview("amzn", request)).status());
            assertEquals(0, direct.calls);
            assertTrue(http.paths.getLast().contains("provider=" + provider));
            var override = new FundamentalsImport.ImportRequest(provider, cik, SyncSource.DIRECT);
            assertEquals(404, assertThrows(ApiProblem.class, () -> imports.preview("amzn", override)).status());
            assertEquals(1, direct.calls);
        }
        assertEquals(2, http.paths.size());
    }

    @Test
    void statusUsesReadEndpointAndRejectsMissingBudgetData() {
        http.json("""
            {"asOf":"2026-01-03T18:00:00Z","activePriceFeeds":60,"duePriceFeeds":40,"dueSplitChecks":2,"stalePriceFeeds":7,
             "eodhd":{"dailyLimit":20,"unitsUsedToday":15,"remaining":4,"reserve":1,"priceUnits":15,"fundamentalUnits":0},
             "sync":[{"dataset":"prices","provider":"eodhd","enabled":true,"running":0,"queued":0,"failedRuns":1,"partial":2,"deferred":0,
                      "lastSuccessfulRun":"2026-01-02T22:32:00Z","nextScheduledAt":"2026-01-03T22:30:00Z"},
                     {"dataset":"fundamentals","provider":"eodhd","enabled":false,"running":0,"queued":0,"failedRuns":0,"partial":0,"deferred":0}]}
            """);
        var result = client.status();
        assertEquals(40, result.duePriceFeeds());
        assertEquals(4, result.eodhd().remaining());
        assertEquals(Instant.parse("2026-01-03T22:30:00Z"), result.sync().getFirst().nextScheduledAt());
        assertNull(result.sync().getFirst().lastFailure());
        assertEquals("prices", result.sync().getFirst().dataset());
        assertTrue(result.sync().getFirst().enabled());
        assertEquals("fundamentals", result.sync().getLast().dataset());
        assertEquals("eodhd", result.sync().getLast().provider());
        assertFalse(result.sync().getLast().enabled());
        assertNull(result.sync().getLast().nextScheduledAt());
        assertEquals(List.of("/api/status"), http.paths);
        http.json("{\"asOf\":\"2026-01-03T18:00:00Z\"}");
        assertThrows(ProviderError.class, client::status);
    }

    @Test
    void downloadUsesServiceTimeAndOnlyAdvancesFromCommittedWatermark(@TempDir Path temp) throws Exception {
        var through = Instant.parse("2026-01-03T18:00:00Z");
        for (var since : new Instant[]{null,through}) {
            http.json("{\"asOf\":\"2026-01-03T18:00:00Z\"}");
            http.replies.add(new Reply(200,"application/zip","data"));
            var file = temp.resolve("sample.zip");
            assertEquals(through,client.download(file,since,false,100));
            assertEquals("data",Files.readString(file));
        }
        assertEquals(List.of("/api/status","/api/exports/market-data.zip",
                "/api/status","/api/exports/market-data.zip?updatedSince=2026-01-03T17%3A00%3A00Z"),http.paths);
    }

    @Test
    void fullDownloadOmitsIncrementalFilterButStillChecksTheWatermark(@TempDir Path temp) {
        var watermark = Instant.parse("2026-01-03T18:00:00Z");
        http.json("{\"asOf\":\"2026-01-03T18:00:00Z\"}");
        http.replies.add(new Reply(200, "application/zip", "data"));
        http.json("{\"asOf\":\"2026-01-03T17:59:59Z\"}");
        var file = temp.resolve("data.zip");
        assertEquals(watermark, client.download(file, watermark, true, 100));
        assertThrows(ProviderError.class, () -> client.download(file, watermark, true, 100));
        assertEquals(List.of("/api/status", "/api/exports/market-data.zip", "/api/status"), http.paths);
    }

    @Test
    void sourceClockCannotMoveBehindTheCheckpoint(@TempDir Path temp) {
        http.json("{\"asOf\":\"2026-01-03T17:59:59Z\"}");
        var since = Instant.parse("2026-01-03T18:00:00Z");
        var ex = assertThrows(ProviderError.class, () -> client.download(temp.resolve("data.zip"), since, false, 100));
        assertEquals("MARKET_DATA_INVALID", ex.code());
        assertEquals(List.of("/api/status"), http.paths);
    }

    @Test
    void errorsAndRedirectsNeverExposeCredentialsOrUpstreamBody() {
        for (int code : List.of(301,401,403,429,503)) {
            http.replies.add(new Reply(code,"text/plain","private upstream body"));
            var failure = assertThrows(ProviderError.class, () -> MarketDataReader.prices(client,KEY,MAPPING,DATE,DATE));
            assertFalse(failure.getMessage().contains("private"));
            assertFalse(failure.getMessage().contains("test-key"));
        }
    }

    @Test
    void followsRelativeCursorLinksAndStopsAtTheFinalPage() {
        var next = DATE.plusDays(1);
        String query = "from=" + DATE + "&isin=" + ISIN + "&limit=1000&provider=EODHD&to=" + next;
        String link = "</api/prices?cursor=abc-123_z&" + query + ">; rel=\"next\"";
        http.replies.add(new Reply(200, "application/json", "[" + PRICE + "]", "Link", link));
        http.json("[" + PRICE.replace(DATE.toString(), next.toString()) + "]");
        var quotes = MarketDataReader.prices(client, KEY, MAPPING, DATE, next).getFirst();
        assertEquals(List.of(DATE, next), quotes.batch().prices().stream().map(PriceInput::date).toList());
        assertEquals(Instant.parse("2026-01-02T18:00:00Z"), quotes.revisions().get(DATE));
        assertEquals(List.of(http.paths.getFirst(), http.paths.getFirst() + "&cursor=abc-123_z"), http.paths);
        assertFalse(http.paths.getFirst().contains("offset="));
    }

    @Test
    void cursorCannotChangeHostDatasetFiltersOrLoop() {
        String link = "</api/splits?cursor=next&isin=" + ISIN + "&limit=1000>; rel=\"next\"";
        String row = "[{\"isin\":\"" + ISIN + "\",\"provider\":\"EODHD\"}]";
        for (String invalid : List.of(link.replace("</", "<https://other.invalid/"), link.replace("splits", "prices"),
                link.replace(ISIN, "US0378331005"), link.replace("&limit", "&cursor=other&limit"),
                link.replace("next&", "bad%26filter&"))) {
            http.replies.add(new Reply(200, "application/json", row, "Link", invalid));
            assertThrows(ProviderError.class, () -> client.rows("splits", KEY, "", _ -> {}));
        }
        for (int i = 0; i < 2; i++) http.replies.add(new Reply(200, "application/json", row, "Link", link));
        assertThrows(ProviderError.class, () -> client.rows("splits", KEY, "", _ -> {}));
        assertEquals(7, http.paths.size());
    }

    @Test
    void fullPageWithoutLinkDoesNotTriggerAnExtraRequest() {
        http.json("[" + String.join(",", java.util.Collections.nCopies(1000, PRICE)) + "]");
        var dates = new ArrayList<String>();
        client.rows("prices", KEY, "", row -> dates.add(row.path("date").asText()));
        assertEquals(1000, dates.size());
        assertEquals(1, http.paths.size());
    }

    @Test
    void problemDetailsAreMappedLocallyAndAnErrorNeverTriggersCryptoFallback() {
        var key = new MarketDataClient.Key(null, "BTC");
        for (var entry : Map.of(400, "bad_request", 404, "not_found", 503, "service_unavailable").entrySet()) {
            http.replies.add(new Reply(entry.getKey(), "application/problem+json",
                    "{\"status\":" + entry.getKey() + ",\"code\":\"" + entry.getValue() + "\",\"detail\":\"private\"}"));
            var ex = assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE));
            assertEquals(switch (entry.getKey()) {
                case 400 -> "MARKET_DATA_QUERY";
                case 404 -> "MARKET_DATA_NOT_FOUND";
                default -> "MARKET_DATA_UNAVAILABLE";
            }, ex.code());
            assertFalse(ex.getMessage().contains("private"));
        }
        http.replies.add(new Reply(403, "application/problem+json", "malformed"));
        assertEquals("MARKET_DATA_FORBIDDEN", assertThrows(ProviderError.class,
                () -> MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE)).code());
        assertEquals(4, http.paths.size());
    }

    @Test
    void retriesOnlyOnceForShortRetryAfterAndNeverSleepsForLongDelays() {
        var busy = new Reply(429, "application/problem+json", "{}", "Retry-After", "0");
        http.replies.add(busy);
        http.json("[]");
        assertTrue(MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE).isEmpty());
        assertEquals(http.paths.getFirst(), http.paths.getLast());
        http.replies.add(busy);
        http.replies.add(busy);
        assertEquals("RATE_LIMITED", assertThrows(ProviderError.class,
                () -> MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE)).code());
        http.replies.add(new Reply(429, "text/plain", "private", "Retry-After", "120"));
        var ex = assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE));
        assertTrue(ex.getMessage().contains("120"));
        assertEquals(5, http.paths.size());
    }

    @Test
    void busyExportRetriesTheDownloadWithoutChangingTheCheckpoint(@TempDir Path temp) throws Exception {
        http.json("{\"asOf\":\"2026-01-03T18:00:00Z\"}");
        http.replies.add(new Reply(429, "application/problem+json", "{}", "Retry-After", "0"));
        http.replies.add(new Reply(200, "application/zip", "archive"));
        Path file = temp.resolve("retry.zip");
        assertEquals(Instant.parse("2026-01-03T18:00:00Z"), client.download(file, null, true, 100));
        assertEquals("archive", Files.readString(file));
        assertEquals(List.of("/api/status", "/api/exports/market-data.zip",
                "/api/exports/market-data.zip"), http.paths);
    }

    @Test
    void selectionIsCanonicalAndEmptyMeansPauseOnly() {
        var scope = new MarketDataSelection(false, MarketDataSelection.Dataset.ALL,
                List.of("crypto:BTC", ISIN, ISIN), List.of("EUR/CHF"), List.of("USD"));
        var normalized = MarketDataSelection.validate(scope, false);
        assertEquals(List.of(ISIN, "crypto:BTC"), normalized.instruments());
        assertEquals(normalized, client.selection(client.encode(normalized)));
        assertTrue(MarketDataSelection.validate(MarketDataSelection.paused(), true).empty());
        assertThrows(ApiProblem.class, () -> MarketDataSelection.validate(MarketDataSelection.paused(), false));
        for (var invalid : List.of(
                new MarketDataSelection(true, MarketDataSelection.Dataset.ALL, List.of(ISIN), List.of(), List.of()),
                new MarketDataSelection(false, MarketDataSelection.Dataset.FX, List.of(ISIN), List.of(), List.of()),
                new MarketDataSelection(false, MarketDataSelection.Dataset.ALL, List.of("crypto:BTC,crypto:ETH"), List.of(), List.of()),
                new MarketDataSelection(false, MarketDataSelection.Dataset.ALL, List.of(), List.of("EUR/EUR"), List.of())))
            assertThrows(ApiProblem.class, () -> MarketDataSelection.validate(invalid, true));
    }

    @Test
    void catalogKeepsQuoteCurrencyAndTradingDaySeparateFromLastSuccessfulFetch() {
        var reader = new MarketDataClient(http, new ObjectMapper().findAndRegisterModules(),
                Optional.of(ENDPOINT), Optional.of("test-key"), Optional.empty());
        http.json("""
            {"instruments":[{"id":1,"key":"US0378331005","name":"Apple","kind":"STOCK","currency":"USD",
                "symbol":"AAPL","organizationId":42,"wkn":"865985","exchange":"XNAS","activeFeeds":2,
                "lastPriceSync":"2026-01-05T22:00:00Z","latestQuote":{"currency":"EUR","exchange":"XETR",
                    "source":"EODHD.APC.XETRA","close":"185.20","date":"2026-01-02","updatedAt":"2026-01-02T18:15:00Z"}},
                {"id":2,"key":"crypto:BTC","name":"Bitcoin","kind":"CRYPTO","currency":"","symbol":"BTC"}],
             "pairs":[],"currencies":[]}
            """);
        var rows = reader.fetch("sync-catalog", MarketDataCatalogResource.RemoteCatalog.class).instruments();
        assertEquals(42L, rows.getFirst().organizationId());
        assertEquals("EUR", rows.getFirst().latestQuote().currency());
        assertEquals(DATE, rows.getFirst().latestQuote().date());
        assertEquals(Instant.parse("2026-01-05T22:00:00Z"), rows.getFirst().lastPriceSync());
        assertNull(rows.getLast().latestQuote());
        assertNull(rows.getLast().activeFeeds());
    }

    @Test
    void managementCredentialIsExplicitAndOnlyUsedForGlobalWrites(@TempDir Path temp) throws Exception {
        assertFalse(client.canManage());
        assertThrows(ApiProblem.class, () -> client.write("DELETE", "organizations/1", null));
        assertThrows(IllegalArgumentException.class, () -> new MarketDataClient(http, new ObjectMapper(),
                Optional.of(ENDPOINT), Optional.of("test-key"), Optional.of("test-key")));
        var admin = new MarketDataClient(http, new ObjectMapper(), Optional.of(ENDPOINT),
                Optional.of("test-key"), Optional.of("write-key"));
        assertTrue(admin.canManage());
        http.json("{\"asOf\":\"2026-01-03T18:00:00Z\"}");
        http.replies.add(new Reply(200, "application/zip", "archive"));
        var scope = new MarketDataSelection(false, MarketDataSelection.Dataset.SPLITS, List.of(ISIN), List.of(), List.of());
        admin.download(temp.resolve("selection.zip"), Instant.parse("2026-01-01T10:00:00Z"), false, 100, admin.encode(scope));
        var request = http.requests.getLast();
        assertEquals("POST", request.method());
        assertEquals("/api/exports/market-data.zip", request.uri().getPath());
        var body = HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription s) { body.onSubscribe(s); }
            public void onNext(ByteBuffer buf) { body.onNext(List.of(buf)); }
            public void onError(Throwable error) { body.onError(error); }
            public void onComplete() { body.onComplete(); }
        });
        var json = new ObjectMapper().readTree(body.getBody().toCompletableFuture().join());
        assertEquals("2026-01-01T09:00:00Z", json.path("updatedSince").asText());
        assertEquals(ISIN, json.path("instruments").get(0).asText());
        http.replies.add(new Reply(201, "application/json", "{\"id\":7}"));
        assertEquals(7, admin.write("POST", "organizations", Map.of("name", "Example")));
        http.replies.add(new Reply(429, "text/plain", "private", "Retry-After", "0"));
        var problem = assertThrows(ApiProblem.class, () -> admin.write("POST", "organizations", Map.of("name", "Example")));
        assertFalse(problem.getMessage().contains("private"));
        assertEquals(4, http.requests.size());
    }

    @Test
    void editingAnInstrumentPreservesIssuerAndFundDetailsWithoutCopyingReadOnlyFields() throws Exception {
        var mapper = new ObjectMapper();
        var admin = new MarketDataClient(http, mapper, Optional.of(ENDPOINT),
                Optional.of("test-key"), Optional.of("write-key"));
        var session = new de.stockify.auth.AccountContext() {
            @Override public void requireAdmin() {}
        };
        var resource = new MarketDataManagementResource(session, admin);
        http.json("""
            {"id":12,"name":"Test Fund","kind":"ETF","isin":"US0231351067","ticker":"FUND",
             "organization":{"id":7,"name":"Issuer"},"benchmark":"Example","expenseRatioPct":"0.23",
             "distribution":"ACCUMULATING","replication":"Physical","fundamentals":[]}
            """);
        var details = resource.instrument(12);
        var editable = mapper.readTree(admin.encode(details));
        assertEquals(7, editable.path("organizationId").intValue());
        assertEquals("0.23", editable.path("expenseRatioPct").textValue());
        assertEquals("ACCUMULATING", editable.path("distribution").textValue());
        assertEquals("Example", editable.path("benchmark").textValue());
        assertEquals("Physical", editable.path("replication").textValue());
        assertFalse(editable.has("organization") || editable.has("fundamentals") || editable.has("id"));
        http.replies.add(new Reply(204, "application/json", ""));
        resource.updateInstrument(12, details);
        assertEquals(List.of("/api/instruments/12", "/api/instruments/12"), http.paths);
        assertEquals("PUT", http.requests.getLast().method());
        http.json("""
            {"id":13,"name":"Bitcoin","kind":"CRYPTO","assetCode":"BTC","fundamentals":[]}
            """);
        var coin = resource.instrument(13);
        assertNull(coin.organizationId());
        assertEquals("BTC", coin.assetCode());
        assertThrows(ApiProblem.class, () -> new MarketDataManagementResource(session, client).updateInstrument(12, details));
    }

    private record Reply(int statusCode, String type, String payload, String header, String value) implements HttpResponse.ResponseInfo {
        Reply(int status, String type, String payload) { this(status, type, payload, null, null); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public HttpHeaders headers() {
            return HttpHeaders.of(header == null ? Map.of("Content-Type", List.of(type))
                    : Map.of("Content-Type", List.of(type), header, List.of(value)), (_, _) -> true);
        }
    }

    private static class Transport extends ProviderHttp {
        final List<HttpRequest> requests = new ArrayList<>();
        final ArrayDeque<Reply> replies = new ArrayDeque<>();
        final List<String> paths = new ArrayList<>();
        Transport() { super(null); }
        void json(String body) { replies.add(new Reply(200, "application/json; charset=utf-8", body)); }

        @Override
        <T> HttpResponse<T> sendMarketData(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            requests.add(request);
            boolean write = request.method().equals("POST") && request.uri().getPath().equals("/api/organizations")
                    || request.method().equals("PUT") && request.uri().getPath().equals("/api/instruments/12");
            assertEquals(List.of(write ? "Bearer write-key" : "Bearer test-key"), request.headers().allValues("Authorization"));
            if (!write && !request.uri().getPath().endsWith("/market-data.zip")) assertEquals("GET", request.method());
            assertTrue(request.uri().toString().startsWith(ENDPOINT + "/api/"));
            assertFalse(request.uri().toString().contains("test-key"));
            paths.add(request.uri().toString().substring(ENDPOINT.length()));
            var reply = replies.remove();
            var subscriber = handler.apply(reply);
            subscriber.onSubscribe(new Flow.Subscription() {
                public void request(long amount) {}
                public void cancel() {}
            });
            subscriber.onNext(List.of(ByteBuffer.wrap(reply.payload().getBytes(StandardCharsets.UTF_8))));
            subscriber.onComplete();
            T body = subscriber.getBody().toCompletableFuture().join();
            return new HttpResponse<>() {
                public T body() { return body; }
                public int statusCode() { return reply.statusCode(); }
                public HttpHeaders headers() { return reply.headers(); }
                public URI uri() { return request.uri(); }
                public HttpRequest request() { return request; }
                public HttpClient.Version version() { return reply.version(); }
                public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
                public Optional<SSLSession> sslSession() { return Optional.empty(); }
            };
        }
    }
}
