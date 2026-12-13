package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

import static de.stockify.catalog.ReferenceCatalog.*;
import static org.junit.jupiter.api.Assertions.*;

class ReferenceCatalogTest {
    private final ReferenceCatalog catalog = new ReferenceCatalog();

    @Test
    void codesHaveDifferentFormatsAndCannotBeRenamedByPut() {
        assertDoesNotThrow(() -> CURRENCIES.validate("EUR"));
        assertDoesNotThrow(() -> COUNTRIES.validate("DE"));
        assertDoesNotThrow(() -> INDUSTRIES.validate("CUSTOM_FUND"));
        assertDoesNotThrow(() -> EXCHANGES.validate("XETRA.DE"));
        assertThrows(ApiProblem.class, () -> COUNTRIES.validate("EUR"));
        assertThrows(ApiProblem.class, () -> CURRENCIES.validate("eur"));
        assertThrows(ApiProblem.class, () -> SECTORS.validate("a b"));
        assertThrows(ApiProblem.class, () -> PROVIDERS.validate("A.B"));
        assertEquals(400, assertThrows(ApiProblem.class, () ->
                catalog.save(CURRENCIES, "EUR", new Currency("USD", "Dollar", "$"))).status());
        assertEquals(400, assertThrows(ApiProblem.class, () ->
                catalog.save(COUNTRIES, null, new Country("DE", " "))).status());
    }

    @Test
    void reservedEntriesAndReferencesAreConflicts() {
        assertEquals(409, assertThrows(ApiProblem.class, () -> catalog.delete(CURRENCIES, "EUR")).status());
        assertEquals(409, assertThrows(ApiProblem.class, () -> catalog.delete(PROVIDERS, "SEC")).status());
        for (String code : new String[]{"23503", "23505"}) {
            var failure = CatalogWrites.failure(new SQLException("Internal DB details", code));
            assertEquals(409, assertInstanceOf(ApiProblem.class, failure).status());
            assertFalse(failure.getMessage().contains("Internal DB details"));
        }
    }
}
