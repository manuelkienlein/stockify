package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.marketdata.MarketModels.InstrumentKind;
import de.stockify.shared.ApiProblem;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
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
    void matchesOnlyUnambiguousNativeCoinsAcrossBookingCurrencies() throws SQLException {
        var btc = new InstrumentInput("btc", null, "BTC", "Bitcoin", InstrumentKind.CRYPTO, "USD", null, null);
        var other = new InstrumentInput("another", null, "BTC", "Another", InstrumentKind.CRYPTO, "USD", null, null);
        var trade = new InstrumentInput("tr-btc", null, "BTC", "Bitcoin", InstrumentKind.CRYPTO, "EUR", null, null);
        var available = new java.util.HashMap<>(Map.of("btc", btc));
        var repository = new LedgerRepository(null) {
            @Override
            Map<String, InstrumentInput> instruments(Connection db, Collection<String> ids, Collection<String> isins,
                                                     Collection<String> coins) {
                assertEquals(List.of("BTC"), coins);
                return available;
            }

            @Override
            Map<BrokerKey, String> brokerAliases(Connection db, LedgerModels.Source source, Collection<String> ids) {
                return Map.of();
            }
        };
        var source = LedgerModels.Source.TRADE_REPUBLIC;
        var book = ImportCatalog.load(repository, null, source, List.of(), List.of(trade));
        assertEquals("btc", book.aliases().get("tr-btc"));
        assertFalse(book.requiresMapping("tr-btc"));
        available.put("another", other);
        assertTrue(ImportCatalog.load(repository, null, source, List.of(), List.of(trade)).requiresMapping("tr-btc"));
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
