package de.stockify.synchronization;

import de.stockify.catalog.CatalogService.Profile;
import de.stockify.marketdata.MarketModels.FundamentalsInput;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

interface ReportProvider {
    record Download(String source, String issuer, List<FundamentalsInput> periods) {}

    ProviderId source();
    boolean enabled();

    /** Cache is scoped to one batch and shared by share classes of the same issuer. */
    Download reports(Profile profile, String cik, LocalDate through, Map<String, Download> cache);
}
