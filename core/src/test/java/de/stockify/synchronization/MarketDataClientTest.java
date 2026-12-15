package de.stockify.synchronization;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.catalog.CatalogService.Profile;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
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
            {"isin":"US0231351067","listingId":12,"currency":"USD","source":"EODHD.AMZN.US","date":"2026-01-02",
             "close":"12.123456789012345678","volume":"0","updatedAt":"2026-01-02T18:00:00Z"}
            """;
    private static final String BITCOIN = PRICE.replace("\"isin\":\"US0231351067\"", "\"isin\":\"\",\"assetCode\":\"BTC\"")
            .replace("AMZN.US", "BTC-USD.CC");
    private static final FeedMapping BTC_EUR = FeedMapping.of("BTC-EUR.CC", "EUR", false);
    private final Transport http = new Transport();
    private final MarketDataClient client = configured(ENDPOINT, "test-key");

    static MarketDataClient direct() {
        return new MarketDataClient(null,new ObjectMapper(),Optional.empty(),Optional.empty());
    }

    private MarketDataClient configured(String base, String key) {
        return new MarketDataClient(http, new ObjectMapper(), Optional.of(base), Optional.of(key));
    }

    @AfterEach
    void close() {
        http.stop();
    }

    @Test
    void directAccessIsDefaultAndPartialConfigurationFailsClosed() {
        assertFalse(direct().enabled());
        assertTrue(client.enabled());
        assertEquals(ENDPOINT + "/api/v1/", configured(ENDPOINT+"/api/v1/", "key").endpoint());
        assertEquals("https://svc.test/md/api/v1/", configured("https://svc.test/md/", "key").endpoint());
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
        http.json("[" + recent + "," + recent.replace("EODHD.AMZN.US","MANUAL") + "]");
        http.json("""
                [{"isin":"US0231351067","exDate":"2021-05-04","newUnits":2,"oldUnits":1,"source":"EODHD"}]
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
        var run = sync.runPrices(instrument, false, null);
        assertEquals(1, run.pricesUpserted());
        assertEquals(1, run.splitsUpserted());
        http.replies.add(new Reply(401,"text/plain","secret"));
        assertEquals("MARKET_DATA_AUTH", sync.runPrices(instrument, false, null).failure().code());
        assertEquals(3, http.paths.size());
    }

    @Test
    void priceLookupWithoutLocalMappingReadsOnlyOneStoredSeriesAndDistinguishesUnchangedFromEmpty() {
        var date = LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
        var quote = PRICE.replace(DATE.toString(), date.toString());
        http.json("[" + quote + "]");
        http.json("[]");
        http.json("[" + quote.replace("EODHD.AMZN.US", "MANUAL") + "]");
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
        var unchanged = sync.runPrices(instrument, false, null);
        assertEquals(MarketSync.State.SUCCESS, unchanged.state());
        assertEquals(0, unchanged.pricesUpserted());
        assertEquals(MarketSync.State.NO_DATA, sync.runPrices(instrument, false, null).state());
        assertEquals(MarketSync.State.NO_DATA, sync.runPrices(instrument, false, null).state());
        assertEquals(6, http.paths.size());
        for (int i = 0; i < 6; i += 2) {
            assertTrue(http.paths.get(i).startsWith("/api/v1/prices?isin=" + ISIN + "&"));
            assertTrue(http.paths.get(i + 1).startsWith("/api/v1/splits?isin=" + ISIN + "&"));
        }
    }

    @Test
    void splitsAreInstrumentWideAndRejectBadRatiosBeforeWriting() {
        String split = """
                {"isin":"US0231351067","exDate":"2020-05-04","newUnits":1,"oldUnits":10,"source":"EODHD"}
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
        assertEquals("/api/v1/splits?isin=" + ISIN + "&limit=1000&offset=0", http.paths.getFirst());
        for (String invalid : List.of(split + "," + split, split.replace("EODHD", "OTHER"),
                split.replace(ISIN, "US0378331005"), split.replace("2020-05-04", "2020-02-31"),
                split.replace(":10,", ":0,"), split.replace(":10,", ":1,"),
                split.replace(":10,", ":1.5,"), split.replace(":10,", ":2147483648,"))) {
            http.json("[" + invalid + "]");
            assertThrows(ProviderError.class, () -> MarketDataReader.splits(client, KEY, "amzn"));
        }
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
        var quotes = MarketDataReader.prices(client, key, null, DATE, DATE).orElseThrow();
        assertEquals("EODHD.BTC-USD.CC", quotes.batch().source());
        assertTrue(http.paths.getFirst().startsWith("/api/v1/prices?assetCode=BTC&"));
        http.json("[" + BITCOIN.replace("BTC", "ETH") + "]");
        assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, key, null, DATE, DATE));
    }

    @Test
    void aRecentEuroQuoteDoesNotShortenTheFirstDollarImportForBitcoin() {
        var today = LocalDate.now(java.time.ZoneOffset.UTC);
        var older = today.minusDays(300);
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
                new MarketDataImport(null, null, prices, null)).runPrices(instrument, false, null);
        assertEquals(MarketSync.State.SUCCESS, result.state());
        assertEquals(2, result.pricesUpserted());
        assertEquals(today.minusDays(364), result.from());
        assertEquals(1, http.paths.size());
    }

    @Test
    void coinSelectionPrefersTheConfiguredSeriesAndNeverMixesListings() {
        var key = MarketDataClient.Key.forInstrument(InstrumentKind.CRYPTO, null, "BTC");
        var euro = BITCOIN.replace("USD", "EUR").replace("\"listingId\":12", "\"listingId\":13");
        var pound = BITCOIN.replace("USD", "GBP").replace("\"listingId\":12", "\"listingId\":14");
        http.json("[" + BITCOIN + "," + pound + "," + euro + "]");
        var selected = MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE).orElseThrow().batch();
        assertEquals(BTC_EUR.source(), selected.source());
        assertEquals("EUR", selected.currency());
        assertEquals(1, selected.prices().size());

        http.json("[" + BITCOIN + "," + pound + "]");
        var error = assertThrows(ProviderError.class, () -> MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE));
        assertEquals("MARKET_DATA_AMBIGUOUS", error.code());
        http.json("[" + BITCOIN.replace("EODHD.BTC-USD.CC", "MANUAL") + "]");
        assertTrue(MarketDataReader.prices(client, key, BTC_EUR, DATE, DATE).isEmpty());
        http.json("[" + PRICE.replace("AMZN.US", "AMZN.F") + "]");
        assertTrue(MarketDataReader.prices(client, KEY, MAPPING, DATE, DATE).isEmpty());
    }

    @Test
    void mixedIdentifiersAndWrongCurrenciesCannotEnterTheFeed() {
        for (String data : List.of(PRICE.replace(ISIN,"US0378331005"), PRICE.replace("USD","GBP"),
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
                {"isin":"US0231351067","source":"SEC.0001018724","fiscalYear":2025,"fiscalPeriod":"FY",
                 "currency":"USD","periodEnd":"2025-12-31","periodStart":"2025-01-01","revenue":"125.08"}
                """;
        http.json("[" + report + "," + report.replace("SEC.0001018724","EODHD.AMZN.US") + "]");
        var result = MarketDataReader.reports(client, profile, ProviderId.SEC, null, DATE);
        assertEquals("SEC.0001018724", result.source());
        assertEquals(1, result.periods().size());
        assertEquals(new BigDecimal("125.08"),result.periods().getFirst().revenue());
        assertThrows(ApiProblem.class, () -> MarketDataReader.reports(client,profile,ProviderId.SEC,"123",DATE));
        assertEquals(1,http.paths.size());
    }

    @Test
    void statusUsesReadEndpointAndRejectsMissingBudgetData() {
        http.json("""
            {"asOf":"2026-01-03T18:00:00Z","activePriceFeeds":60,"duePriceFeeds":40,"dueSplitChecks":2,"stalePriceFeeds":7,
             "eodhd":{"dailyLimit":20,"unitsUsedToday":15,"remaining":4,"reserve":1,"priceUnits":15,"fundamentalUnits":0},
             "sync":[{"scope":"prices","running":0,"queued":0,"failedRuns":1,"partial":2,"deferred":0,
                      "lastSuccessfulRun":"2026-01-02T22:32:00Z","nextScheduledAt":"2026-01-03T22:30:00Z"}]}
            """);
        var result = client.status();
        assertEquals(40, result.duePriceFeeds());
        assertEquals(4, result.eodhd().remaining());
        assertEquals(Instant.parse("2026-01-03T22:30:00Z"), result.sync().getFirst().nextScheduledAt());
        assertNull(result.sync().getFirst().lastFailure());
        assertEquals(List.of("/api/v1/status"), http.paths);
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
        assertEquals(List.of("/api/v1/status","/api/v1/exports/market-data.zip",
                "/api/v1/status","/api/v1/exports/market-data.zip?updatedSince=2026-01-03T17%3A00%3A00Z"),http.paths);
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
        assertEquals(List.of("/api/v1/status", "/api/v1/exports/market-data.zip", "/api/v1/status"), http.paths);
    }

    @Test
    void sourceClockCannotMoveBehindTheCheckpoint(@TempDir Path temp) {
        http.json("{\"asOf\":\"2026-01-03T17:59:59Z\"}");
        var since = Instant.parse("2026-01-03T18:00:00Z");
        var ex = assertThrows(ProviderError.class, () -> client.download(temp.resolve("data.zip"), since, false, 100));
        assertEquals("MARKET_DATA_INVALID", ex.code());
        assertEquals(List.of("/api/v1/status"), http.paths);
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

    private record Reply(int statusCode, String type, String payload) implements HttpResponse.ResponseInfo {
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public HttpHeaders headers() { return HttpHeaders.of(Map.of("Content-Type",List.of(type)), (_,_) -> true); }
    }

    private static class Transport extends ProviderHttp {
        final ArrayDeque<Reply> replies = new ArrayDeque<>();
        final List<String> paths = new ArrayList<>();
        Transport() { super(null); }
        void json(String body) { replies.add(new Reply(200, "application/json; charset=utf-8", body)); }

        @Override
        <T> HttpResponse<T> sendMarketData(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            assertEquals("GET",request.method());
            assertEquals(List.of("Bearer test-key"),request.headers().allValues("Authorization"));
            assertTrue(request.uri().toString().startsWith(ENDPOINT + "/api/v1/"));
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
