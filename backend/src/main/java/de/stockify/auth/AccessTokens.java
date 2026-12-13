package de.stockify.auth;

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
    private static final String ACTIVE = """
            SELECT id, name, scope, created_at, expires_at FROM access_token
            WHERE user_id = ? AND expires_at > now()
            """;

    enum TokenScope {
        READ_ONLY, PORTFOLIO_WRITE, CATALOG_WRITE, USER_ADMIN;

        boolean allows(TokenAccess.Area area, boolean read) {
            return switch (area) {
                case IDENTITY -> true;
                case USERS -> this == USER_ADMIN;
                case READ -> this != USER_ADMIN;
                case PORTFOLIO -> this == PORTFOLIO_WRITE || read && this == READ_ONLY;
                case CATALOG -> this == CATALOG_WRITE || read && this != USER_ADMIN;
            };
        }
    }

    record TokenInput(String name, TokenScope scope, Integer expiresInDays) {}
    record AccessToken(UUID id, String name, TokenScope scope, Instant createdAt, Instant expiresAt) {}
    record IssuedToken(AccessToken token, String secret) {}
    record Principal(Accounts.User user, TokenScope scope) {}

    private final DataSource database;

    @Inject
    AccessTokens(DataSource database) {
        this.database = database;
    }

    List<AccessToken> list(UUID owner) {
        return rows(database, ACTIVE + " ORDER BY created_at DESC, id", AccessTokens::metadata, owner);
    }

    AccessToken get(UUID owner, UUID id) {
        return rows(database, ACTIVE + " AND id = ?", AccessTokens::metadata, owner, id).stream()
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Access token not found."));
    }

    IssuedToken issue(Accounts.User user, TokenInput input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().length() > 80
                || input.name().codePoints().anyMatch(Character::isISOControl)) {
            throw ApiProblem.badRequest("Provide a token name of 1 to 80 characters.");
        }
        int days = input.expiresInDays() == null ? 30 : input.expiresInDays();
        if (days < 1 || days > 365) throw ApiProblem.badRequest("Token lifetime must be 1 to 365 days.");
        TokenScope scope = input.scope() == null ? TokenScope.READ_ONLY : input.scope();
        if ((scope == TokenScope.CATALOG_WRITE || scope == TokenScope.USER_ADMIN) && user.role() != Accounts.Role.ADMIN) {
            throw ApiProblem.forbidden("This scope requires an administrator.");
        }
        String secret = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(PasswordHash.randomBytes(32));
        var token = rows(database, """
                INSERT INTO access_token (id, user_id, name, scope, token_hash, expires_at)
                VALUES (?, ?, ?, ?, ?, now() + ? * interval '1 day')
                RETURNING id, name, scope, created_at, expires_at
                """, AccessTokens::metadata, UUID.randomUUID(), user.id(), input.name().strip(), scope.name(),
                Accounts.digest(secret), days).getFirst();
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

    Principal authenticate(String header) {
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)
                || !header.substring(7).matches(PREFIX + "[A-Za-z0-9_-]{43}")) throw invalidToken();
        return rows(database, """
                SELECT u.id, u.email, u.role, u.portfolio_id, t.scope
                  FROM access_token t JOIN "user" u ON u.id = t.user_id
                 WHERE t.token_hash = ? AND t.expires_at > now()
                   AND (t.scope NOT IN ('CATALOG_WRITE', 'USER_ADMIN') OR u.role = 'ADMIN')
                """, row -> new Principal(Accounts.user(row), TokenScope.valueOf(row.getString("scope"))),
                Accounts.digest(header.substring(7))).stream().findFirst().orElseThrow(AccessTokens::invalidToken);
    }

    private static ApiProblem invalidToken() {
        return ApiProblem.unauthorized("Invalid or expired access token.");
    }

    private static AccessToken metadata(ResultSet row) throws SQLException {
        return new AccessToken(row.getObject("id", UUID.class), row.getString("name"),
                TokenScope.valueOf(row.getString("scope")), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("expires_at").toInstant());
    }
}
