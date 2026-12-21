package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import static de.stockify.ledger.LedgerModels.*;

final class LedgerValidation {
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]*");
    private static final Pattern PORTFOLIO_ID = Pattern.compile("[a-z0-9][a-z0-9-]*");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern ISIN = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");

    private LedgerValidation() {
    }

    static PortfolioInput portfolio(PortfolioInput input) {
        if (input == null) {
            throw ApiProblem.badRequest("A portfolio is required.");
        }
        String id = text(input.id(), 64, "Portfolio ID", true);
        if (!PORTFOLIO_ID.matcher(id).matches()) {
            throw ApiProblem.badRequest("Portfolio ID may contain only lowercase letters, digits or hyphens.");
        }
        String baseCurrency = currency(input.baseCurrency());
        return new PortfolioInput(id, portfolioName(input.name()), baseCurrency);
    }

    static String portfolioName(String name) {
        return text(name, 160, "Portfolio name", true);
    }

    static String isin(String value) {
        String isin = text(value, 12, "ISIN", false);
        if (isin != null) {
            isin = isin.toUpperCase(Locale.ROOT);
            if (!ISIN.matcher(isin).matches()) {
                throw ApiProblem.badRequest("Invalid ISIN.");
            }
        }
        return isin;
    }

    static InstrumentInput instrument(InstrumentInput input) {
        if (input == null || input.kind() == null) {
            throw ApiProblem.badRequest("Every instrument needs a kind.");
        }
        return new InstrumentInput(identifier(input.id(), 96, "Instrument ID"), isin(input.isin()),
            text(input.symbol(), 40, "Symbol", true), text(input.name(), 200, "Instrument name", true),
            input.kind(), currency(input.currency()), text(input.sector(), 100, "Sector", false),
            text(input.country(), 80, "Country", false));
    }

    static EntryInput entry(EntryInput input, String baseCurrency, boolean imported) {
        if (input == null || input.type() == null || input.date() == null) {
            throw ApiProblem.badRequest("Every transaction needs a booking date and type.");
        }
        LocalDate date = checkDate(input.date());
        BookingType type = input.type();
        String instrumentId = optionalIdentifier(input.instrumentId(), 96, "Instrument ID");
        BigDecimal fee = input.fee() == null ? BigDecimal.ZERO : decimal(input.fee(), "Fee", true);
        BigDecimal quantity = decimal(input.quantity(), "Quantity", false);
        BigDecimal unitPrice = decimal(input.unitPrice(), "Unit price", false);
        // Preserve reported gross amounts, including original foreign settlements.
        BigDecimal gross = input.amount();
        if (gross == null && (type == BookingType.BUY || type == BookingType.SELL)
                && quantity != null && unitPrice != null) {
            gross = quantity.multiply(unitPrice).setScale(cashScale(baseCurrency), java.math.RoundingMode.HALF_UP);
        }
        BigDecimal amount = decimal(gross, "Amount", true);
        String currency = input.currency() == null ? baseCurrency : currency(input.currency());
        OffsetDateTime timestamp = input.timestamp() == null ? null
            : input.timestamp().withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

        if (!currency.equals(baseCurrency)) {
            throw ApiProblem.badRequest("The booking currency must match the portfolio currency.");
        }
        if (fee.signum() < 0 || (type != BookingType.SPLIT && amount.signum() <= 0)) {
            throw ApiProblem.badRequest("Amounts must be positive and fees must be non-negative.");
        }
        if (timestamp != null && (timestamp.getYear() < 1899 || timestamp.getYear() > 2101)) {
            throw ApiProblem.badRequest("The timestamp must be within the supported booking date range.");
        }

        switch (type) {
            case BUY, SELL -> {
                requireInstrument(instrumentId);
                if (quantity == null || quantity.signum() <= 0 || unitPrice == null || unitPrice.signum() <= 0) {
                    throw ApiProblem.badRequest("Trades require a positive quantity and unit price.");
                }
            }
            case SPLIT -> {
                requireInstrument(instrumentId);
                if (quantity == null || quantity.signum() == 0 || unitPrice != null
                    || amount.signum() != 0 || fee.signum() != 0) {
                    throw ApiProblem.badRequest("A split requires a nonzero signed quantity, zero amount and fee, and no price.");
                }
            }
            default -> {
                if (type == BookingType.DIVIDEND) {
                    requireInstrument(instrumentId);
                }
                if (quantity != null || unitPrice != null) {
                    throw ApiProblem.badRequest("Quantity and unit price are reserved for trades and splits.");
                }
            }
        }

        UUID existingEntryId = input.existingEntryId();
        if (!imported && existingEntryId != null) {
            throw ApiProblem.badRequest("Existing entry IDs are only supported for imports.");
        }
        String reference = text(input.externalReference(), 255, "External reference", imported && existingEntryId == null);
        if (reference == null && existingEntryId != null) {
            reference = exportedEntryReference(existingEntryId);
        }
        return new EntryInput(instrumentId, date, timestamp, type, amount, fee, quantity, unitPrice, currency,
            reference, note(input.note()), existingEntryId);
    }

    record Conversion(EntryInput booked, Settlement original) {}

    static Conversion foreign(String baseCurrency, ForeignBooking request) {
        if (request == null || request.booking() == null) throw ApiProblem.badRequest("Buchung fehlt.");
        String code = currency(request.booking().currency());
        if (code.equals(baseCurrency) || request.booking().type() == BookingType.SPLIT)
            throw ApiProblem.badRequest("Eine Fremdwährungsbuchung benötigt einen Geldbetrag in Fremdwährung.");
        BigDecimal rate = decimal(request.exchangeRate(), "Exchange rate", true);
        if (rate.signum() <= 0) throw ApiProblem.badRequest("Der Abrechnungskurs muss positiv sein.");
        EntryInput row = entry(request.booking(), code, false);
        var original = new Settlement(code, row.amount(), row.fee(), row.unitPrice(), rate);
        int scale = cashScale(baseCurrency);
        var booked = new EntryInput(row.instrumentId(),row.date(),row.timestamp(),row.type(),
                convert(row.amount(),rate,scale),convert(row.fee(),rate,scale),row.quantity(),
                convert(row.unitPrice(),rate,18),baseCurrency,row.externalReference(),row.note());
        return new Conversion(entry(booked,baseCurrency,false), original);
    }

    // Cash precision is also used by the web preview. Custom catalog codes default to two digits.
    static int cashScale(String currency) {
        return switch (currency) {
            case "BIF", "CLP", "DJF", "GNF", "ISK", "JPY", "KMF", "KRW", "PYG",
                    "RWF", "UGX", "UYI", "VND", "VUV", "XAF", "XOF", "XPF" -> 0;
            case "BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND" -> 3;
            case "CLF", "UYW" -> 4;
            default -> 2;
        };
    }

    private static BigDecimal convert(BigDecimal amount, BigDecimal rate, int scale) {
        return amount == null ? null : amount.multiply(rate).setScale(scale, java.math.RoundingMode.HALF_UP);
    }

    static String exportedEntryReference(UUID existingEntryId) {
        return "stockify:" + existingEntryId;
    }

    static String filename(String raw) {
        String filename = text(raw, 255, "Filename", true);
        int separator = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        return text(filename.substring(separator + 1), 255, "Filename", true);
    }

    static String identifier(String value, int length, String name) {
        String id = text(value, length, name, true);
        if (!ID.matcher(id).matches()) {
            throw ApiProblem.badRequest(name + " may contain only lowercase letters, digits, dots, underscores or hyphens.");
        }
        return id;
    }

    static String optionalIdentifier(String value, int length, String name) {
        return value == null || value.isBlank() ? null : identifier(value, length, name);
    }

    static String searchTerm(String value) {
        return text(value, 200, "Search term", false);
    }

    static LocalDate queryDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return checkDate(LocalDate.parse(value));
        } catch (DateTimeParseException exception) {
            throw ApiProblem.badRequest("Dates must use YYYY-MM-DD.");
        }
    }

    private static LocalDate checkDate(LocalDate date) {
        if (date.getYear() < 1900 || date.getYear() > 2100) {
            throw ApiProblem.badRequest("Dates must be between 1900 and 2100.");
        }
        return date;
    }

    private static String currency(String value) {
        String normalized = text(value, 3, "Currency", true).toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(normalized).matches()) {
            throw ApiProblem.badRequest("Currency must be a three-letter code.");
        }
        return normalized;
    }

    private static BigDecimal decimal(BigDecimal value, String name, boolean required) {
        if (value == null) {
            if (required) {
                throw ApiProblem.badRequest(name + " is required.");
            }
            return null;
        }
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        if ((long) value.precision() - value.scale() > 20) {
            throw ApiProblem.badRequest(name + " exceeds NUMERIC(38,18) precision.");
        }
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 18) {
            throw ApiProblem.badRequest(name + " exceeds NUMERIC(38,18) precision.");
        }
        return normalized.scale() < 0 ? normalized.setScale(0) : normalized;
    }

    private static void requireInstrument(String instrumentId) {
        if (instrumentId == null) {
            throw ApiProblem.badRequest("This transaction type requires an instrument.");
        }
    }

    static String note(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalized.length() > 500 || normalized.codePoints()
            .anyMatch(code -> Character.isISOControl(code) && code != '\n' && code != '\t')) {
            throw ApiProblem.badRequest("Note is invalid or too long.");
        }
        return normalized;
    }

    private static String text(String value, int length, String name, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw ApiProblem.badRequest(name + " is required.");
            }
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.length() > length || trimmed.codePoints().anyMatch(Character::isISOControl)) {
            throw ApiProblem.badRequest(name + " is invalid or too long.");
        }
        return trimmed;
    }
}
