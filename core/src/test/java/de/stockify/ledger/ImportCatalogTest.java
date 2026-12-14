package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.marketdata.MarketModels.InstrumentKind;
import de.stockify.shared.ApiProblem;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImportCatalogTest {
    private static InstrumentInput stock(String id, String isin) {
        return new InstrumentInput(id, isin, "ABC", "Issuer", InstrumentKind.STOCK, "EUR", null, null);
    }

    @Test
    void neverReassignsAnExistingIdToAnotherIsin() {
        var existing = stock("held", "DE0000000001");
        var other = stock("other", "GB0000000002");
        var imported = stock("held", other.isin());
        assertThrows(ApiProblem.class, () -> ImportCatalog.match(imported, existing, Map.of(other.isin(), other)));
        assertSame(other, ImportCatalog.match(stock("broker", other.isin()), null, Map.of(other.isin(), other)));
    }

    @Test
    void unresolvedAliasesWaitForApprovalWhileCashNeedsNoInstrument() {
        var catalog = new ImportCatalog(Map.of("broker", "pending", "mapped", "held"), Set.of("pending"));
        assertTrue(catalog.requiresMapping("broker"));
        assertTrue(catalog.requiresMapping("unknown"));
        assertFalse(catalog.requiresMapping("mapped"));
        assertFalse(catalog.requiresMapping(null));
    }
}
