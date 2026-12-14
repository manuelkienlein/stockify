package de.stockify.fundamentals;

import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static de.stockify.fundamentals.FundamentalsStore.metrics;
import static de.stockify.marketdata.MarketModels.*;
import static org.junit.jupiter.api.Assertions.*;

class ReportScopeTest {
    private static final BigDecimal EPS = new BigDecimal("0.123456789012345678");
    private static final FundamentalsInput COMBINED = new FundamentalsInput(LocalDate.of(2025,12,31),
            2025, FiscalPeriod.FY,"EUR", BigDecimal.TEN, null, null, EPS, null, null, null);

    @Test void scopeIsAppliedOnTheServerEvenForCombinedPayloads() {
        var company = metrics(COMBINED, ReportScope.COMPANY, false);
        assertEquals(10, company.get("revenue").intValue());
        assertFalse(company.has("eps"));
        var share = metrics(COMBINED, ReportScope.SHARE, false);
        assertEquals(EPS, share.get("eps").decimalValue());
        assertFalse(share.has("revenue"));
    }

    @Test void newReportsCanIncludeBothComponentsWithoutPrecisionLoss() {
        var data = metrics(COMBINED, null, false);
        assertEquals(EPS, data.get("eps").decimalValue());
        assertEquals(10, data.get("revenue").intValue());
    }

    @Test void manualWritesRequireOnePeriodAndAnExplicitRevision() {
        var store = new FundamentalsStore(null);
        for (var batch : List.of(
                new FundamentalsBatchInput("MANUAL", List.of(COMBINED)),
                new FundamentalsBatchInput("MANUAL", List.of(COMBINED), ReportScope.COMPANY, -1L),
                new FundamentalsBatchInput("MANUAL", List.of(COMBINED), null, 1L),
                new FundamentalsBatchInput("MANUAL", List.of(COMBINED, COMBINED), null, 0L))) {
            assertEquals(400, assertThrows(ApiProblem.class, () -> store.save("abc", batch, null)).status());
        }
    }

    @Test void onlyExplicitCorrectionsCanResetTheLastField() {
        var empty = new FundamentalsInput(LocalDate.of(2025,12,31),2025,FiscalPeriod.FY,
                "USD", null,null,null,null,null,null,null);
        assertThrows(ApiProblem.class, () -> metrics(empty, ReportScope.SHARE, false));
        assertThrows(ApiProblem.class, () -> metrics(empty, null, true));
        assertEquals("company", metrics(empty, ReportScope.COMPANY,true).get("reset").textValue());
        assertEquals("share", metrics(empty, ReportScope.SHARE,true).get("reset").textValue());
    }
}
