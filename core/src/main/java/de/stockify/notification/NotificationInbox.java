package de.stockify.notification;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.shared.Jdbc.query;
import static de.stockify.shared.Jdbc.rows;

@ApplicationScoped
class NotificationInbox implements NotificationPublisher {
    @Inject DataSource database;
    @Inject Event<Published> published;

    @Override
    @Transactional
    public Notification publish(UUID userId, Draft draft) {
        validate(draft);
        var notification = rows(database, """
                INSERT INTO notification (user_id, type, title, body)
                SELECT id, ?, ?, ? FROM "user" WHERE id = ?
                RETURNING id, type, title, body, created_at, read_at
                """, NotificationInbox::message, draft.type().name(), draft.title().strip(),
                draft.body().strip(), userId).stream().findFirst()
                .orElseThrow(() -> ApiProblem.notFound("User not found."));
        published.fire(new Published(userId, notification));
        return notification;
    }

    static void validate(Draft draft) {
        if (draft == null || draft.type() == null) throw ApiProblem.badRequest("Notification type is required.");
        if (draft.title() == null || draft.title().isBlank() || draft.title().length() > 160
                || draft.title().codePoints().anyMatch(Character::isISOControl)) {
            throw ApiProblem.badRequest("Provide a single-line title of 1 to 160 characters.");
        }
        if (draft.body() == null || draft.body().isBlank() || draft.body().length() > 4000
                || draft.body().indexOf(0) >= 0) {
            throw ApiProblem.badRequest("Provide a message of 1 to 4000 characters.");
        }
    }

    List<Notification> list(UUID owner, boolean unreadOnly, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) throw ApiProblem.badRequest("Invalid notification page.");
        return rows(database, """
                SELECT id, type, title, body, created_at, read_at FROM notification WHERE user_id = ?
                """ + (unreadOnly ? " AND read_at IS NULL" : "") + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                NotificationInbox::message, owner, limit, offset);
    }

    long unreadCount(UUID owner) {
        return rows(database, "SELECT count(*) FROM notification WHERE user_id = ? AND read_at IS NULL",
                row -> row.getLong(1), owner).getFirst();
    }

    void markAllRead(UUID owner) {
        try (var connection = database.getConnection();
             var statement = query(connection,
                     "UPDATE notification SET read_at = now() WHERE user_id = ? AND read_at IS NULL", owner)) {
            statement.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot mark notifications as read", error);
        }
    }

    void setRead(UUID owner, UUID id, boolean read) {
        change(owner, id, read
                ? "UPDATE notification SET read_at = coalesce(read_at, now())"
                : "UPDATE notification SET read_at = NULL");
    }

    void delete(UUID owner, UUID id) {
        change(owner, id, "DELETE FROM notification");
    }

    private void change(UUID owner, UUID id, String sql) {
        try (var connection = database.getConnection();
             var statement = query(connection, sql + " WHERE user_id = ? AND id = ?", owner, id)) {
            if (statement.executeUpdate() == 0) throw ApiProblem.notFound("Notification not found.");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot change notification", error);
        }
    }

    private static Notification message(ResultSet row) throws SQLException {
        var read = row.getTimestamp("read_at");
        return new Notification(row.getObject("id", UUID.class), Type.valueOf(row.getString("type")),
                row.getString("title"), row.getString("body"), row.getTimestamp("created_at").toInstant(),
                read == null ? null : read.toInstant());
    }
}
