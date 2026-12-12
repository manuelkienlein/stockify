package de.stockify.marketdata;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

final class PriceTimestampDeserializer extends JsonDeserializer<OffsetDateTime> {
    @Override
    public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(OffsetDateTime.class, "recordedAt must be an ISO-8601 offset timestamp.");
        }
        String value = parser.getText();
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw context.weirdStringException(value, OffsetDateTime.class, "recordedAt must be an ISO-8601 offset timestamp.");
        }
    }
}
