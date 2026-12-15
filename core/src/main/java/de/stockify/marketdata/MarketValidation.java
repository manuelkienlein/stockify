package de.stockify.marketdata;

import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static de.stockify.marketdata.MarketModels.InstrumentInput;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;
import static de.stockify.marketdata.MarketModels.PriceInput;

public final class MarketValidation {
    private static final Pattern EODHD_SYMBOL = Pattern.compile("[A-Z0-9][A-Z0-9._-]{0,40}\\.[A-Z0-9]{1,10}");

    private MarketValidation() {
    }

    public static String instrumentId(String value) {
        if (value == null || !value.matches("[a-z0-9][a-z0-9._-]{0,95}")) {
            throw ApiProblem.badRequest("Invalid instrument ID.");
        }
        return value;
    }

    public static String portfolioId(String value) {
        if (value == null || !value.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            throw ApiProblem.badRequest("Invalid portfolio ID.");
        }
        return value;
    }

    public static InstrumentInput instrument(InstrumentInput input) {
        if (input == null || input.kind() == null) {
            throw ApiProblem.badRequest("An instrument and its kind are required.");
        }
        String isin = optional(input.isin(), 12, "ISIN");
        if (isin != null) {
            isin = isin.toUpperCase(Locale.ROOT);
            if (!isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) {
                throw ApiProblem.badRequest("Invalid ISIN format.");
            }
        }
        return new InstrumentInput(
                instrumentId(input.id()), isin,
                required(input.symbol(), 40, "Symbol"), required(input.name(), 200, "Name"), input.kind(),
                currency(input.currency()), optional(input.sector(), 100, "Sector"), optional(input.country(), 80, "Country")
        );
    }

    public static String query(String value) {
        String query = optional(value, 200, "Search query");
        return query == null ? "" : query.toLowerCase(Locale.ROOT);
    }

    public static void page(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 1000) {
            throw ApiProblem.badRequest("Offset must be non-negative and limit must be between 1 and 1000.");
        }
    }

    public static LocalDate queryDate(String value, String label) {
        if (value == null) {
            return null;
        }
        try {
            return calendarDate(LocalDate.parse(value), label);
        } catch (DateTimeParseException exception) {
            throw ApiProblem.badRequest(label + " must be an ISO date (YYYY-MM-DD).");
        }
    }

    public static String eodhdSymbol(String symbol) {
        String normalized = symbol.strip().toUpperCase(Locale.ROOT);
        if (!EODHD_SYMBOL.matcher(normalized).matches()) throw ApiProblem.badRequest("Invalid EODHD symbol.");
        return normalized;
    }

    public static String currency(String value) {
        String currency = required(value, 3, "Currency").toUpperCase(Locale.ROOT);
        if (!currency.matches("[A-Z]{3}")) {
            throw ApiProblem.badRequest("Currency must be a three-letter code.");
        }
        return currency;
    }

    public static String source(String value) {
        String source = required(value, 64, "Source").toUpperCase(Locale.ROOT);
        if (!source.matches("[A-Z0-9][A-Z0-9._-]{0,63}")) {
            throw ApiProblem.badRequest("Source must be a provider identifier such as MANUAL.");
        }
        return source;
    }

    public static PriceBatchInput priceBatch(PriceBatchInput input) {
        if (input == null || input.prices() == null || input.prices().isEmpty() || input.prices().size() > 1000) {
            throw ApiProblem.badRequest("A price batch must contain between 1 and 1000 prices.");
        }
        String source = source(input.source());
        String currency = currency(input.currency());
        Set<LocalDate> dates = new HashSet<>();
        List<PriceInput> prices = new ArrayList<>();
        for (PriceInput price : input.prices()) {
            validatePrice(price);
            if (!dates.add(price.date())) {
                throw ApiProblem.badRequest("A batch cannot contain two prices for the same date.");
            }
            OffsetDateTime timestamp = price.recordedAt();
            if (timestamp == null) {
                prices.add(price);
                continue;
            }
            if (!source.equals("MANUAL")) {
                throw ApiProblem.badRequest("Recorded at is only supported for MANUAL prices.");
            }
            if (!timestamp.toLocalDate().equals(price.date())) {
                throw ApiProblem.badRequest("Recorded at must use the quote date in its original offset.");
            }
            prices.add(new PriceInput(price.date(), price.open(), price.high(), price.low(), price.close(), price.volume(),
                    timestamp.withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS),price.adjustedClose()));
        }
        return new PriceBatchInput(source, currency, List.copyOf(prices));
    }

    private static void validatePrice(PriceInput price) {
        if (price == null) {
            throw ApiProblem.badRequest("A price cannot be null.");
        }
        calendarDate(price.date(), "Price date");
        decimal(price.close(), "Close", true);
        if (price.adjustedClose()!=null) decimal(price.adjustedClose(),"Adjusted close",true);
        if (!(price.open() == null && price.high() == null && price.low() == null)) {
            decimal(price.open(), "Open", true);
            decimal(price.high(), "High", true);
            decimal(price.low(), "Low", true);
            if (price.high().compareTo(price.open().max(price.close())) < 0
                    || price.low().compareTo(price.open().min(price.close())) > 0) {
                throw ApiProblem.badRequest("The high and low must enclose the open and close.");
            }
        }
        if (price.volume() != null) {
            decimal(price.volume(), "Volume", false);
        }
    }

    public static LocalDate calendarDate(LocalDate date, String label) {
        if (date == null || date.getYear() < 1900 || date.getYear() > 2100) {
            throw ApiProblem.badRequest(label + " must be between 1900 and 2100.");
        }
        return date;
    }

    private static void decimal(BigDecimal value, String label, boolean positive) {
        if (value == null || (positive ? value.signum() <= 0 : value.signum() < 0)) {
            throw ApiProblem.badRequest(label + (positive ? " must be positive." : " must be non-negative."));
        }
        numericPrecision(value, label);
    }

    public static void numericPrecision(BigDecimal value, String label) {
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 18 || (long) normalized.precision() - normalized.scale() > 20) {
            throw ApiProblem.badRequest(label + " exceeds numeric precision (20 integer and 18 fractional digits).");
        }
    }

    private static String required(String value, int maxLength, String label) {
        String result = optional(value, maxLength, label);
        if (result == null) {
            throw ApiProblem.badRequest(label + " is required.");
        }
        return result;
    }

    private static String optional(String value, int maxLength, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = value.strip();
        if (cleaned.length() > maxLength || cleaned.indexOf('\0') >= 0) {
            throw ApiProblem.badRequest(label + " has an invalid value or exceeds " + maxLength + " characters.");
        }
        return cleaned;
    }
}
