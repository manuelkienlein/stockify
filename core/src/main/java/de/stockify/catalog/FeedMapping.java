package de.stockify.catalog;

import de.stockify.marketdata.MarketValidation;

public record FeedMapping(String symbol, String currency, boolean fundamentals) {
    public String source() {
        return "EODHD." + symbol;
    }

    public static FeedMapping of(String symbol, String currency, boolean fundamentals) {
        return new FeedMapping(MarketValidation.eodhdSymbol(symbol), MarketValidation.currency(currency), fundamentals);
    }
}
