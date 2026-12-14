package de.stockify.marketdata;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import de.stockify.shared.ApiProblem;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

import static de.stockify.marketdata.MarketModels.PriceBatchInput;
import static de.stockify.marketdata.MarketModels.PriceInput;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MarketValidationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 8);

    @Test
    void manualQuoteDateUsesOriginalOffsetBeforeNormalizingToUtc() throws IOException {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .setTimeZone(TimeZone.getTimeZone(ZoneOffset.UTC))
                .enable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
        PriceBatchInput request = mapper.readValue("""
                {"source":"manual","currency":"EUR","prices":[
                    {"date":"2026-12-08","close":"52.75","recordedAt":"2026-12-08T00:15:00.123456789+01:00"}
                ]}
                """, PriceBatchInput.class);
        assertEquals(ZoneOffset.ofHours(1), request.prices().getFirst().recordedAt().getOffset());

        PriceInput price = MarketValidation.priceBatch(request).prices().getFirst();
        assertEquals(DATE, price.date());
        assertEquals(OffsetDateTime.parse("2026-12-07T23:15:00.123456Z"), price.recordedAt());
        assertEquals(new BigDecimal("52.75"), price.close());
    }

    @Test
    void utcMatchDoesNotOverrideMismatchedLocalDate() {
        var price = priceAt("2026-12-09T00:15:00+01:00");
        assertThrows(ApiProblem.class, () -> MarketValidation.priceBatch(new PriceBatchInput("MANUAL", "EUR", List.of(price))));
    }

    @Test
    void providerQuotesCannotSetRecordedAt() {
        var price = priceAt("2026-12-08T18:15:00+01:00");
        assertThrows(ApiProblem.class, () -> MarketValidation.priceBatch(new PriceBatchInput("EODHD.TEST.US", "EUR", List.of(price))));
    }

    @Test
    void dailyPricesCanOmitTime() {
        var price = new PriceInput(DATE, null, null, null, new BigDecimal("52.75"), null);
        for (String source : List.of("MANUAL", "EODHD.TEST.US")) {
            PriceInput validated = MarketValidation.priceBatch(new PriceBatchInput(source, "EUR", List.of(price))).prices().getFirst();
            assertNull(validated.recordedAt());
        }
    }

    @Test
    void priceTimeMustBeAnOffsetTimestampString() {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        for (String value : List.of("1796732100", "\"1796732100\"", "\"2026-12-08T12:15:00\"")) {
            String json = """
                    {"date":"2026-12-08","close":"52.75","recordedAt":%s}
                    """.formatted(value);
            assertThrows(JacksonException.class, () -> mapper.readValue(json, PriceInput.class));
        }
    }

    private static PriceInput priceAt(String timestamp) {
        return new PriceInput(DATE, null, null, null, new BigDecimal("52.75"), null, OffsetDateTime.parse(timestamp));
    }
}
