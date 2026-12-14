package de.stockify.marketdata;

import de.stockify.shared.ApiProblem;

public final class SecIdentifier {
    private SecIdentifier() {}

    public static String cik(String value) {
        if (value == null || !value.strip().matches("[0-9]{1,10}") || Long.parseLong(value.strip()) == 0) {
            throw ApiProblem.badRequest("Die SEC-CIK muss aus 1 bis 10 Ziffern bestehen und größer als null sein.");
        }
        String digits = value.strip();
        return "0".repeat(10 - digits.length()) + digits;
    }

    public static String usTicker(String isin, String symbol, String providerSymbol) {
        if (isin != null && isin.startsWith("US")) {
            if (providerSymbol != null && providerSymbol.endsWith(".US")) return providerSymbol.substring(0, providerSymbol.length() - 3);
            if (symbol != null && !symbol.isBlank()) return symbol;
        }
        return null;
    }
}
