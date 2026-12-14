package de.stockify.catalog;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import java.util.Locale;
import java.util.regex.Pattern;

public record FeedMapping(String symbol, String currency, boolean fundamentals) {
    private static final Pattern SYMBOL = Pattern.compile("[A-Z0-9][A-Z0-9._-]{0,40}\\.[A-Z0-9]{1,10}");

    public String source() {
        return "EODHD." + symbol;
    }

    public static FeedMapping of(String symbol, String currency, boolean fundamentals) {
        String normalized = symbol.strip().toUpperCase(Locale.ROOT);
        if (!SYMBOL.matcher(normalized).matches()) throw ApiProblem.badRequest("Invalid EODHD symbol.");
        return new FeedMapping(normalized, MarketValidation.currency(currency), fundamentals);
    }
}
