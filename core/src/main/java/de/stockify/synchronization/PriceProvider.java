package de.stockify.synchronization;

import de.stockify.catalog.FeedMapping;
import de.stockify.marketdata.MarketEventsService.ActionInput;
import de.stockify.marketdata.MarketModels.PriceInput;
import java.time.LocalDate;
import java.util.List;

interface PriceProvider {
    ProviderId source();
    boolean enabled();
    List<ActionInput> splits(String id, FeedMapping mapping, LocalDate through);
    List<PriceInput> prices(FeedMapping mapping, LocalDate from, LocalDate to);
}
