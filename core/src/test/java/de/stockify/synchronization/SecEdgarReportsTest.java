package de.stockify.synchronization;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.marketdata.MarketModels;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static de.stockify.marketdata.MarketModels.FiscalPeriod.*;
import static org.junit.jupiter.api.Assertions.*;

class SecEdgarReportsTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 11);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String Q2_ACCESSION = "second";
    private static final String Q3_ACCESSION = "third";
    private static final String FY_ACCESSION = "annual";
    private static final String START = "2025-01-27";
    private static final String[] ACCESSIONS = {"first", Q2_ACCESSION, Q3_ACCESSION, FY_ACCESSION};
    private static final String[] ENDS = {"2025-04-27", "2025-07-27", "2025-10-26", "2026-01-25"};
    private static final String[] FILED = {"2025-05-28", "2025-08-27", "2025-11-26", "2026-02-25"};
    private static final String[] PERIODS = {"Q1", "Q2", "Q3", "FY"};

    @Test
    void usesFiscalPeriodAndDerivesOnlyAdditiveQuarterValues() {
        var payload = JSON.createObjectNode();
        var gaap = payload.putObject("us-gaap");
        series(gaap, "NetCashProvidedByUsedInOperatingActivities", "USD", 40, 100, 160, 250);
        series(gaap, "PaymentsToAcquirePropertyPlantAndEquipment", "USD", 10, 25, 45, 70);
        series(gaap, "RevenueFromContractWithCustomerExcludingAssessedTax", "USD", 100, 200, 320, 500);
        series(gaap, "EarningsPerShareDiluted", "USD/shares", 1, 3, 5, 9);
        series(gaap, "Assets", "USD", 300, 330, 355, 410);
        var revenue = gaap.withObjectProperty("RevenueFromContractWithCustomerExcludingAssessedTax").withObjectProperty("units").withArrayProperty("USD");
        // A comparative quarter in a later filing has that filing's fiscal label, but belongs to an older reporting period.
        fact(revenue.addObject(), FY_ACCESSION, "FY", "2024-01-29", ENDS[1], 999);
        // A standalone quarter in the current filing takes precedence over subtracting year-to-date observations.
        fact(revenue.addObject(), Q3_ACCESSION, "Q3", "2025-07-28", ENDS[2], 121);
        var eps = gaap.withObjectProperty("EarningsPerShareDiluted").withObjectProperty("units").withArrayProperty("USD/shares");
        fact(eps.addObject(), Q2_ACCESSION, "Q2", "2025-04-28", ENDS[1], 2);

        var rows = SecEdgarReports.parse(filings(), payload, TODAY);

        assertEquals(5, rows.size());
        assertTrue(rows.stream().allMatch(row -> row.fiscalYear() == 2026 && row.currency().equals("USD")));
        var annual = rows.stream().filter(row -> row.fiscalPeriod() == FY).findFirst().orElseThrow();
        assertEquals("annual", annual.documentRefs());
        assertEquals(LocalDate.parse(START), annual.periodStart());
        assertEquals(new BigDecimal("180"), annual.freeCashFlow());
        assertEquals(new BigDecimal("9"), annual.eps());
        assertEquals(LocalDate.parse(FILED[3]), annual.publishedOn());
        var second = rows.stream().filter(row -> row.fiscalPeriod() == Q2).findFirst().orElseThrow();
        assertEquals(new BigDecimal("45"), second.freeCashFlow());
        assertEquals(new BigDecimal("2"), second.eps());
        assertEquals(new BigDecimal("100"), second.revenue());
        var third = rows.stream().filter(row -> row.fiscalPeriod() == Q3).findFirst().orElseThrow();
        assertEquals(new BigDecimal("121"), third.revenue());
        assertNull(third.eps());
        var fourth = rows.stream().filter(row -> row.fiscalPeriod() == Q4).findFirst().orElseThrow();
        assertEquals("annual,third", fourth.documentRefs());
        assertEquals(LocalDate.parse(ENDS[2]).plusDays(1), fourth.periodStart());
        assertEquals(new BigDecimal("65"), fourth.freeCashFlow());
        assertEquals(new BigDecimal("410"), fourth.totalAssets());
        assertEquals(new BigDecimal("180"), fourth.revenue());
        assertNull(fourth.eps());
    }

    @Test
    void keepsReportingCurrenciesSeparateAndDoesNotGuessQuarterData() {
        var payload = JSON.createObjectNode();
        var ifrs = payload.putObject("ifrs-full");
        var revenue = ifrs.putObject("Revenue").putObject("units").putArray("EUR");
        fact(revenue.addObject(), FY_ACCESSION, "FY", START, ENDS[3], 500);
        var capex = ifrs.putObject("PurchaseOfPropertyPlantAndEquipmentClassifiedAsInvestingActivities").putObject("units").putArray("USD");
        fact(capex.addObject(), FY_ACCESSION, "FY", START, ENDS[3], 50);
        var cash = ifrs.putObject("CashFlowsFromUsedInOperatingActivities").putObject("units").putArray("EUR");
        fact(cash.addObject(), FY_ACCESSION, "FY", START, ENDS[3], 150);
        fact(revenue.addObject(), Q3_ACCESSION, "Q3", START, ENDS[2], 310);

        var rows = SecEdgarReports.parse(filings(), payload, TODAY);

        assertEquals(List.of(FY, Q4), rows.stream().map(MarketModels.FundamentalsInput::fiscalPeriod).toList());
        assertEquals(new BigDecimal("190"), rows.getLast().revenue());
        assertTrue(rows.stream().allMatch(row -> row.currency().equals("EUR") && row.freeCashFlow() == null));
    }

    @Test
    void bookValueUsesParentEquityAndOutstandingCommonSharesAtTheSamePeriodEnd() {
        var payload = JSON.createObjectNode();
        var gaap = payload.putObject("us-gaap");
        var equity = gaap.putObject("StockholdersEquity").putObject("units").putArray("USD");
        fact(equity.addObject(), FY_ACCESSION, "FY", null, ENDS[3], 73_733_000_000L);
        series(gaap, "Assets", "USD", 300, 330, 355, 410);
        var shares = gaap.putObject("CommonStockSharesOutstanding").putObject("units").putArray("shares");
        fact(shares.addObject(), FY_ACCESSION, "FY", null, "2026-02-25", 10_000_000_000L);
        fact(shares.addObject(), Q3_ACCESSION, "Q3", null, ENDS[2], 15_000_000_000L);
        assertTrue(SecEdgarReports.parse(filings(), payload, TODAY).stream().allMatch(row -> row.bookValuePerShare() == null));

        fact(shares.addObject(), FY_ACCESSION, "FY", null, ENDS[3], 14_773_260_000L);
        var rows = SecEdgarReports.parse(filings(), payload, TODAY);
        assertEquals(new BigDecimal("4.99097694"), rows.getFirst().bookValuePerShare());
        assertTrue(rows.stream().allMatch(row -> row.currency().equals("USD")));

        var preferred = gaap.putObject("PreferredStockSharesOutstanding").putObject("units").putArray("shares");
        fact(preferred.addObject(), FY_ACCESSION, "FY", null, ENDS[3], 1_000_000);
        assertNull(SecEdgarReports.parse(filings(), payload, TODAY).getFirst().bookValuePerShare());
    }

    @Test
    void validatesCompanyIdentifiers() {
        assertEquals("0000320193", SecIdentifier.cik("320193"));
        assertEquals("0000320193", SecIdentifier.cik("0000320193"));
        assertThrows(ApiProblem.class, () -> SecIdentifier.cik("0"));
        assertThrows(ApiProblem.class, () -> SecIdentifier.cik("file/123"));
    }

    private static ObjectNode filings() {
        var recent = JSON.createObjectNode();
        var accession = recent.putArray("accessionNumber");
        var form = recent.putArray("form");
        var end = recent.putArray("reportDate");
        var filing = recent.putArray("filingDate");
        for (int i = 0; i < ACCESSIONS.length; i++) {
            accession.add(ACCESSIONS[i]);
            form.add(i == 3 ? "10-K" : "10-Q");
            end.add(ENDS[i]);
            filing.add(FILED[i]);
        }
        return recent;
    }

    private static void series(ObjectNode taxonomy, String metric, String unit, int... values) {
        var facts = taxonomy.putObject(metric).putObject("units").putArray(unit);
        for (int i = 0; i < values.length; i++) {
            fact(facts.addObject(), ACCESSIONS[i], PERIODS[i], metric.equals("Assets") ? null : START, ENDS[i], values[i]);
        }
    }

    private static void fact(ObjectNode fact, String accession, String period, String start, String end, long value) {
        fact.put("accn", accession).put("fy", 2026).put("fp", period).put("end", end).put("val", value);
        if (start != null) fact.put("start", start);
    }
}
