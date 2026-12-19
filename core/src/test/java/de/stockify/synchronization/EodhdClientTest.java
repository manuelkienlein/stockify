package de.stockify.synchronization;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketModels;
import de.stockify.shared.ApiProblem;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EodhdClientTest {
    private static final LocalDate NOW = LocalDate.of(2026, 12, 9);

    @Test
    void splitHistoryIncludesOlderReverseAndFractionalSplitsAndRejectsBadDatesAndRatios() throws IOException {
        var entries = EodhdClient.parseSplits(json("""
                [{"date":"2014-04-14","split":"1.000000/10.000000"},
                 {"date":"2026-12-09","split":"1.500000/1.000000"}]
                """), "test", NOW);
        assertEquals(2, entries.size());
        assertEquals("test", entries.getFirst().instrumentId());
        assertEquals("EODHD", entries.getFirst().source());
        assertEquals(BigDecimal.ONE, entries.getFirst().newUnits());
        assertEquals(BigDecimal.TEN, entries.getFirst().oldUnits());
        assertEquals(BigDecimal.valueOf(3), entries.getLast().newUnits());
        assertEquals(BigDecimal.TWO, entries.getLast().oldUnits());
        var row = """
                {"date":"2026-12-09","split":"2/1"}
                """;
        for (String invalid : new String[]{row + "," + row, row.replace("09", "10"), row.replace("2/1", "1/0"),
                row.replace("2/1", "1/1"), row.replace("2/1", "0.01/2147483648"), row.replace("2/1", "2e9/1"),
                row.replace("2/1", "1:2"), row.replace("2/1", "1/2/3")}) {
            assertThrows(ProviderError.class, () -> EodhdClient.parseSplits(json("[" + invalid + "]"), "test", NOW));
        }
    }

    @Test
    void priceImportUsesExactAsTradedQuotes() throws IOException {
        var quotes = EodhdClient.parsePrices(json("""
                [{"date":"2026-12-08","open":123.123456789012345678,"high":125.1,
                  "low":121,"close":124.123456789012345678,"adjusted_close":99,"volume":20000000},
                 {"date":"2026-12-09","close":"126.15"}]
                """), "EODHD.TEST.US", "USD", NOW.minusDays(1), NOW);

        assertEquals(2, quotes.size());
        assertEquals(new BigDecimal("124.123456789012345678"), quotes.getFirst().close());
        assertEquals(new BigDecimal("123.123456789012345678"), quotes.getFirst().open());
        assertEquals(new BigDecimal("99"),quotes.getFirst().adjustedClose());
        assertNull(quotes.getLast().adjustedClose());
        assertNull(quotes.getLast().volume());
        assertNull(quotes.getLast().open());
    }

    @Test
    void priceImportRejectsDuplicateDatesAndInvalidProviderResponses() throws IOException {
        var duplicates = json("""
                [{"date":"2026-12-09","close":"11.15"},{"date":"2026-12-09","close":"22.25"}]
                """);
        var outOfRange = json("""
                [{"date":"2026-12-08","close":"11.15"}]
                """);
        var rateError = json("""
                {"error":"Limit reached"}
                """);

        for (var body : new JsonNode[]{duplicates, outOfRange, rateError}) {
            var failure = assertThrows(ProviderError.class,
                    () -> EodhdClient.parsePrices(body, "EODHD.TEST.US", "USD", NOW, NOW));
            assertEquals("INVALID_UPSTREAM_DATA", failure.code());
        }
        assertTrue(EodhdClient.parsePrices(json("[]"), "EODHD.TEST.US", "USD", NOW, NOW).isEmpty());
    }

    @Test
    void fundamentalsJoinOnlyMatchingDatesAndReportingCurrencies() throws IOException {
        var annual = EodhdClient.parseFundamentals(json("""
                {"Financials":{
                  "Income_Statement":{"currency_symbol":"USD","yearly":{
                    "2025-09-30":{"totalRevenue":"991234567891.99","operatingIncome":"-2.25","netIncome":"-1.10"},
                    "2024-09-30":{"totalRevenue":"9.99"},
                    "1999-09-30":{"totalRevenue":"10.99"}},
                    "quarterly":{"2025-09-30":{"totalRevenue":"100.99"}}},
                  "Balance_Sheet":{"currency_symbol":"EUR","yearly":{
                    "2025-09-30":{"totalAssets":"1000123.00"}}},
                  "Cash_Flow":{"currency_symbol":"USD","yearly":{
                    "2025-09-30":{"freeCashFlow":"125.35"}}}
                }}
                """), NOW);

        assertEquals(3, annual.size());
        var euro = annual.getFirst();
        assertEquals("EUR", euro.currency());
        assertEquals(new BigDecimal("1000123.00"), euro.totalAssets());
        assertNull(euro.revenue());
        var dollar = annual.get(1);
        assertEquals("USD", dollar.currency());
        assertEquals(2025, dollar.fiscalYear());
        assertEquals(MarketModels.FiscalPeriod.FY, dollar.fiscalPeriod());
        assertEquals(new BigDecimal("991234567891.99"), dollar.revenue());
        assertEquals(new BigDecimal("125.35"), dollar.freeCashFlow());
        assertNull(dollar.pe());
        assertNull(dollar.totalAssets());
        assertEquals(2024, annual.getLast().fiscalYear());
    }

    @Test
    void fundamentalsRequireKnownReportingCurrency() throws IOException {
        var body = json("""
                {"Income_Statement":{"yearly":{"2025-09-30":{"totalRevenue":"1.00"}}}}
                """);
        assertThrows(ProviderError.class, () -> EodhdClient.parseFundamentals(body, NOW));
    }

    @Test
    void catalogueValidatesTheProviderSymbolAndQuoteCurrency() {
        var mapping = FeedMapping.of(" abc.xetra ", "EUR", true);
        assertEquals("EODHD.ABC.XETRA", mapping.source());
        assertTrue(mapping.fundamentals());
        assertThrows(ApiProblem.class, () -> FeedMapping.of("ABC", "EUR", false));
    }

    @Test
    void syncDefaultsToTheFeedAndCannotEnableUnconfiguredFundamentals() throws IOException {
        var stock = MarketModels.InstrumentKind.STOCK;
        var enabled = new FeedMapping("ABC.US", "USD", true);
        var prices = new FeedMapping("ABC.US", "USD", false);
        var defaults = new ObjectMapper().readValue("{}", MarketSync.Request.class);
        assertTrue(defaults.includeFundamentals(enabled, stock));
        assertFalse(defaults.includeFundamentals(prices, stock));
        assertFalse(new MarketSync.Request(null, NOW, false, null).includeFundamentals(enabled, stock));
        var requested = new MarketSync.Request(null, NOW, true, null);
        assertThrows(ApiProblem.class, () -> requested.includeFundamentals(prices, stock));
        assertThrows(ApiProblem.class, () -> requested.includeFundamentals(enabled, MarketModels.InstrumentKind.ETF));
    }

    @Test
    void dateRangeBackfillsInitiallyThenOverlapsAndBoundsRequests() {
        var defaults = new MarketSync.Request(null, null, false, null);
        assertEquals(new MarketSync.Range(NOW.minusDays(364), NOW), MarketSync.range(defaults, null, NOW));
        assertEquals(new MarketSync.Range(NOW.minusDays(15), NOW), MarketSync.range(defaults, NOW.minusDays(2), NOW));
        assertThrows(ApiProblem.class, () -> MarketSync.range(new MarketSync.Request(NOW.minusDays(730), NOW, false, null), null, NOW));
        assertThrows(ApiProblem.class, () -> MarketSync.range(new MarketSync.Request(NOW, NOW.plusDays(1), false, null), null, NOW));
    }

    @Test
    void providerCredentialsAreSentOnlyToTheOfficialOrTestLoopbackOrigin() {
        assertEquals("eodhd.com", EodhdClient.providerOrigin("https://eodhd.com").getHost());
        assertEquals("127.0.0.1", EodhdClient.providerOrigin("http://127.0.0.1:8123").getHost());
        assertThrows(IllegalStateException.class, () -> EodhdClient.providerOrigin("http://eodhd.com"));
        assertThrows(IllegalStateException.class, () -> EodhdClient.providerOrigin("https://other.example"));
        assertThrows(IllegalStateException.class, () -> EodhdClient.providerOrigin("https://user@eodhd.com"));
    }

    private static JsonNode json(String body) throws IOException {
        return new ObjectMapper().reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
    }
}
