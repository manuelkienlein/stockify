package de.stockify.auth;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.shared.Jdbc.query;
import static de.stockify.shared.Jdbc.rows;

@ApplicationScoped
class AccessTokens {
    private static final String PREFIX = "stockify_";
    private static final String OWNED = """
            SELECT id, name, role, created_at, expires_at FROM access_token
            WHERE user_id = ?
            """;

    enum TokenLifetime {
        P7D, P30D, P90D, P1Y, P3Y, P5Y, UNLIMITED;

        @JsonCreator
        static TokenLifetime fromJson(String value) {
            return valueOf(value);
        }
    }

    record TokenInput(String name, Accounts.Role role, Integer expiresInDays, TokenLifetime lifetime) {
        @JsonAnySetter
        void rejectUnknownField(String field, Object value) {
            throw new IllegalArgumentException("Expected name, role and either lifetime or expiresInDays.");
        }

        // PostgreSQL adds ISO 8601 intervals to the same clock used for created_at.
        String expiryInterval() {
            if (expiresInDays != null) {
                if (lifetime != null) throw ApiProblem.badRequest("Specify either lifetime or expiresInDays.");
                if (expiresInDays < 1 || expiresInDays > 365) throw ApiProblem.badRequest("Use 1 to 365 days.");
                return "P" + expiresInDays + "D";
            }
            if (lifetime == TokenLifetime.UNLIMITED) return null;
            return (lifetime == null ? TokenLifetime.P30D : lifetime).name();
        }

        Accounts.Role requestedRole(Accounts.Role owner) {
            if (role == Accounts.Role.ADMIN && owner != Accounts.Role.ADMIN) {
                throw ApiProblem.forbidden("Only administrators can issue administrator keys.");
            }
            return role == null ? Accounts.Role.USER : role;
        }
    }

    record AccessToken(UUID id, String name, Accounts.Role role, Instant createdAt, Instant expiresAt) {}
    record IssuedToken(AccessToken token, String secret) {}

    private final DataSource database;

    @Inject
    AccessTokens(DataSource database) {
        this.database = database;
    }

    List<AccessToken> list(UUID owner) {
        return rows(database, OWNED + " ORDER BY (expires_at IS NULL OR expires_at > now()) DESC, created_at DESC, id",
                AccessTokens::metadata, owner);
    }

    AccessToken get(UUID owner, UUID id) {
        return rows(database, OWNED + " AND id = ?", AccessTokens::metadata, owner, id).stream()
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Access token not found."));
    }

    IssuedToken issue(Accounts.User user, TokenInput input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().length() > 80
                || input.name().codePoints().anyMatch(Character::isISOControl)) {
            throw ApiProblem.badRequest("Provide a token name of 1 to 80 characters.");
        }
        String interval = input.expiryInterval();
        var role = input.requestedRole(user.role());
        String secret = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(PasswordHash.randomBytes(32));
        var token = rows(database, """
                INSERT INTO access_token (id, user_id, name, role, token_hash, expires_at)
                VALUES (?, ?, ?, ?, ?, now() + CAST(? AS interval))
                RETURNING id, name, role, created_at, expires_at
                """, AccessTokens::metadata, UUID.randomUUID(), user.id(), input.name().strip(), role.name(),
                Accounts.digest(secret), interval).getFirst();
        return new IssuedToken(token, secret);
    }

    void revoke(UUID owner, UUID id) {
        try (var connection = database.getConnection();
             var delete = query(connection, "DELETE FROM access_token WHERE user_id = ? AND id = ?", owner, id)) {
            if (delete.executeUpdate() == 0) throw ApiProblem.notFound("Access token not found.");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot revoke access token", error);
        }
    }

    Accounts.User authenticate(String header) {
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)
                || !header.substring(7).matches(PREFIX + "[A-Za-z0-9_-]{43}")) throw invalidToken();
        return rows(database, """
                SELECT u.id, u.email, t.role, u.portfolio_id
                  FROM access_token t JOIN "user" u ON u.id = t.user_id
                 WHERE t.token_hash = ? AND (t.expires_at IS NULL OR t.expires_at > now())
                   AND (t.role = 'USER' OR u.role = 'ADMIN')
                """, Accounts::user, Accounts.digest(header.substring(7))).stream()
                .findFirst().orElseThrow(AccessTokens::invalidToken);
    }

    private static ApiProblem invalidToken() {
        return ApiProblem.unauthorized("Invalid or expired access token.");
    }

    private static AccessToken metadata(ResultSet row) throws SQLException {
        var expiresAt = row.getTimestamp("expires_at");
        return new AccessToken(row.getObject("id", UUID.class), row.getString("name"),
                Accounts.Role.valueOf(row.getString("role")), row.getTimestamp("created_at").toInstant(),
                expiresAt == null ? null : expiresAt.toInstant());
    }
}
