package de.stockify.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.shared.ApiProblem;
import org.junit.jupiter.api.Test;

import static de.stockify.notification.NotificationPublisher.*;
import static org.junit.jupiter.api.Assertions.*;

class NotificationInboxTest {
    @Test
    void acceptsPlainTextAndMultilineMessagesForEachType() {
        for (var type : Type.values()) {
            NotificationInbox.validate(new Draft(type, "x".repeat(160), "a\n" + "b".repeat(3998)));
        }
    }

    @Test
    void rejectsIncompleteOrInvalidDraftsBeforePublishing() {
        invalid(null);
        invalid(new Draft(null, "Title", "Body"));
        for (String title : new String[]{null, " ", "First\nSecond", "x".repeat(161)}) {
            invalid(new Draft(Type.SYSTEM, title, "Body"));
        }
        for (String body : new String[]{null, " \n ", "a\0b", "x".repeat(4001)}) {
            invalid(new Draft(Type.MESSAGE, "Title", body));
        }
    }

    @Test
    void typeMustBeNamed() throws Exception {
        var mapper = new ObjectMapper();
        assertEquals(Type.PRICE_ALERT, mapper.readValue("\"PRICE_ALERT\"", Type.class));
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class, () -> mapper.readValue("1", Type.class));
    }

    private static void invalid(Draft draft) {
        assertEquals(400, assertThrows(ApiProblem.class, () -> NotificationInbox.validate(draft)).status());
    }
}
