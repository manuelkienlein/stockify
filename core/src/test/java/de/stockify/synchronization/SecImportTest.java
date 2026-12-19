package de.stockify.synchronization;

import de.stockify.catalog.CatalogService;
import de.stockify.catalog.FeedRepository;
import de.stockify.marketdata.MarketModels;
import de.stockify.shared.ApiProblem;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.marketdata.MarketModels.InstrumentKind.STOCK;
import static de.stockify.synchronization.MarketDataBatch.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class SecImportTest {
    @Test
    void previewRejectsAnExplicitCikThatDiffersFromTheIssuerBeforeContactingSec() {
        var catalog = new CatalogService(null) {
            @Override
            public Profile profile(String id) {
                var stock = new MarketModels.InstrumentInput(id, "US0000000001", "TEST", "Test", STOCK, "USD", null, "US");
                return new Profile(stock, null, "Test Inc.", null, null, null, null, null, null, null,
                        "TEST.US", "USD", true, false, "0000000456", UUID.randomUUID());
            }
        };
        var imports = new FundamentalsImport(catalog, null, new ReportProviders(List.of(
            new SecEdgarClient(new com.fasterxml.jackson.databind.ObjectMapper(), null, Optional.empty()))), MarketDataClientTest.direct());
        var request = new FundamentalsImport.ImportRequest(ProviderId.SEC, "789", null);
        var error = assertThrows(ApiProblem.class, () -> imports.preview("test", request));
        assertEquals(409, error.status());
        assertTrue(error.getMessage().contains("SEC-CIK"));
    }

    @Test
    void batchCanUseUsTickerUnlessReportsHaveDifferentCiks() {
        assertTrue(MarketDataBatch.eligible(SEC_REPORTS, stock(false)));
        var ambiguous = stock(true);
        assertFalse(MarketDataBatch.eligible(SEC_REPORTS, ambiguous));
        assertTrue(MarketDataBatch.eligible(PRICES, ambiguous));
        assertTrue(MarketDataBatch.eligible(EODHD_REPORTS, ambiguous));
    }

    private static FeedRepository.MarketData stock(boolean ambiguous) {
        return new FeedRepository.MarketData("test", "Test", "TEST", "US0000000001", STOCK, "TEST.US",
                "USD", true, null, null, null, null, null, ambiguous, null);
    }
}
