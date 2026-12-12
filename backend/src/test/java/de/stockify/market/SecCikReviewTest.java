package de.stockify.market;

import de.stockify.shared.ApiProblem;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static de.stockify.market.MarketDataBatch.Mode.*;
import static de.stockify.market.MarketModels.InstrumentKind.STOCK;
import static org.junit.jupiter.api.Assertions.*;

class SecCikReviewTest {
    private static final String PENDING = "0000000456";

    @Test
    void disputedLegacyIdentifierBlocksSecPreviewEvenWithUsTickerOrExplicitCik() {
        var catalog = new CatalogStore() {
            @Override
            public Profile profile(String id) {
                var stock = new MarketModels.InstrumentInput(id, "US0000000001", "TEST", "Test", STOCK, "USD", null, "US");
                return new Profile(stock, null, "Legacy A", null, null, null, null, null, null, null,
                        "TEST.US", "USD", true, false, null, UUID.randomUUID(), PENDING);
            }
        };
        // Resolution must fail before contacting a data provider.
        var imports = new FundamentalsImport(catalog, null, null, null, Optional.empty());
        for (String requestCik : new String[]{null, PENDING, "0000000789"}) {
            var request = new FundamentalsImport.ImportRequest(FundamentalsImport.Provider.SEC, requestCik);
            var error = assertThrows(ApiProblem.class, () -> imports.preview("test", request));
            assertEquals(409, error.status());
            assertTrue(error.getMessage().contains("SEC-CIK"));
        }
    }

    @Test
    void disputedIssuerOnlyPausesSecData() {
        var stock = new CatalogStore.MarketData("test", "Test", "TEST", "US0000000001", STOCK, "TEST.US",
                "USD", true, null, null, null, null, null, true, PENDING, null);
        assertFalse(MarketDataBatch.eligible(SEC_REPORTS, stock));
        assertTrue(MarketDataBatch.eligible(PRICES, stock));
        assertTrue(MarketDataBatch.eligible(EODHD_REPORTS, stock));
    }
}
