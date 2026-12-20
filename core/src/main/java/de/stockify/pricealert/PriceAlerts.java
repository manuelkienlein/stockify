package de.stockify.pricealert;

import com.fasterxml.jackson.annotation.JsonCreator;
import de.stockify.marketdata.MarketValidation;
import de.stockify.notification.NotificationPublisher;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

public final class PriceAlerts {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PriceAlerts() {}

    public enum Rule {
        AT_OR_ABOVE, AT_OR_BELOW, DRAWDOWN;

        @JsonCreator
        static Rule fromJson(String value) {
            return valueOf(value);
        }

        boolean matches(BigDecimal threshold, Quote quote) {
            return switch (this) {
                case AT_OR_ABOVE -> quote.close.compareTo(threshold) >= 0;
                case AT_OR_BELOW -> quote.close.compareTo(threshold) <= 0;
                case DRAWDOWN -> quote.peak.signum() > 0 && quote.close.multiply(HUNDRED)
                        .compareTo(quote.peak.multiply(HUNDRED.subtract(threshold))) <= 0;
            };
        }
    }

    public record Input(String instrumentId, String currency, Rule rule, BigDecimal threshold) {}
    public record Quote(String currency, LocalDate date, BigDecimal close, BigDecimal peak) {}
    public record Alert(UUID id, String instrumentId, String name, String symbol, Rule rule,
                        BigDecimal threshold, Quote quote, Instant triggeredAt) {
        // A batch can cross a threshold and recover before the last observation.
        // On first observation only the newest quote is relevant.
        Quote firstHit(List<Quote> quotes) {
            if (triggeredAt != null || quotes.isEmpty()) return null;
            if (quote.date == null) return rule.matches(threshold, quotes.getLast()) ? quotes.getLast() : null;
            for (var candidate : quotes) {
                if (!candidate.date.isBefore(quote.date) && rule.matches(threshold, candidate)) return candidate;
            }
            return null;
        }

        NotificationPublisher.Draft message(Quote hit) {
            String unit = " " + hit.currency;
            String detail = switch (rule) {
                case AT_OR_ABOVE -> "Dein Kursziel von " + number(threshold) + unit + " wurde erreicht oder überschritten.";
                case AT_OR_BELOW -> "Deine Untergrenze von " + number(threshold) + unit + " wurde erreicht oder unterschritten.";
                case DRAWDOWN -> {
                    var drop = hit.peak.subtract(hit.close).multiply(HUNDRED).divide(hit.peak, 2, RoundingMode.HALF_UP);
                    yield "Der Rückgang vom 52-Wochen-Hoch von " + number(hit.peak) + unit + " beträgt "
                            + number(drop) + " % (Alarm ab " + number(threshold) + " %).";
                }
            };
            String label = symbol.replaceAll("\\p{Cc}", " ").strip();
            return new NotificationPublisher.Draft(NotificationPublisher.Type.PRICE_ALERT, "Kursalarm für " + label,
                    name + " · " + number(hit.close) + unit + " am "
                    + hit.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) + "\n" + detail);
        }
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    static Input validate(Input input) {
        if (input == null || input.rule == null || input.threshold == null || input.threshold.signum() <= 0
                || (input.rule == Rule.DRAWDOWN && input.threshold.compareTo(HUNDRED) >= 0)) {
            throw ApiProblem.badRequest("Use a positive threshold and a drawdown below 100 percent.");
        }
        MarketValidation.numericPrecision(input.threshold, "Threshold");
        return new Input(MarketValidation.instrumentId(input.instrumentId), MarketValidation.currency(input.currency),
                input.rule, input.threshold);
    }
}
