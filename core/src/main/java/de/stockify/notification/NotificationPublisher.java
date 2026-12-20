package de.stockify.notification;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.time.Instant;
import java.util.UUID;

/** Entry point for Core features. The recipient is a user, independent of the selected portfolio. */
public interface NotificationPublisher {
    enum Type {
        MESSAGE, SYSTEM, PRICE_ALERT, IMPORT;

        @JsonCreator
        static Type fromJson(String value) {
            return valueOf(value);
        }
    }

    record Draft(Type type, String title, String body) {}
    record Notification(UUID id, Type type, String title, String body, Instant createdAt, Instant readAt) {}

    /** Fired once on creation inside the publishing transaction, never on read-state changes. */
    record Published(UUID userId, Notification notification) {}

    Notification publish(UUID userId, Draft draft);
}
