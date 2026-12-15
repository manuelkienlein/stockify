package de.stockify.auth;

import com.fasterxml.jackson.annotation.JsonCreator;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
class Accounts {
    static final int SESSION_SECONDS = 7 * 24 * 60 * 60;
    private static final String DUMMY_HASH = "AAAAAAAAAAAAAAAAAAAAAA.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final long ATTEMPT_WINDOW = TimeUnit.MINUTES.toNanos(5);

    private final DataSource database;
    private final LinkedHashMap<String, Attempts> attempts = new LinkedHashMap<>();

    enum Role {
        USER, ADMIN;

        // Only a named role can grant privileges, never a numeric enum index.
        @JsonCreator
        static Role fromJson(String value) {
            return valueOf(value);
        }
    }

    public record PortfolioSelection(String portfolioId, String displayCurrency) {}
    public record PortfolioPreferences(String portfolioId, String name, String baseCurrency, String displayCurrency,
                                       BigDecimal exchangeRate, LocalDate rateDate, String source) {}

    PortfolioPreferences portfolio(UUID owner) {
        return rows(database, """
                SELECT p.id,p.name,c.code,d.code,f.rate,f.rate_date,f.source
                FROM "user" u JOIN portfolio p ON p.id=u.portfolio_id AND p.owner_id=u.id
                JOIN currency c ON c.id=p.base_currency_id
                LEFT JOIN currency d ON d.id=u.display_currency_id
                LEFT JOIN LATERAL fx_conversion(nullif(c.code,d.code),d.code,current_date) f ON true
                WHERE u.id=?
                """, row -> new PortfolioPreferences(row.getString(1), row.getString(2), row.getString(3),
                row.getString(4), row.getBigDecimal(5), row.getObject(6, LocalDate.class), row.getString(7)),
                owner).getFirst();
    }

    void selectPortfolio(UUID owner, PortfolioSelection selection) {
        if (selection == null || selection.portfolioId() == null) throw ApiProblem.badRequest("Depot fehlt.");
        var currency = selection.displayCurrency();
        if (currency != null && !currency.matches("[A-Z]{3}")) throw ApiProblem.badRequest("Ungültige Anzeigewährung.");
        var updated = rows(database, """
                UPDATE "user" u SET portfolio_id=p.id, display_currency_id=d.id
                FROM portfolio p LEFT JOIN currency d ON d.code=?
                WHERE u.id=? AND p.owner_id=u.id AND p.id=? AND (?::text IS NULL OR d.id IS NOT NULL)
                RETURNING u.id
                """, row -> row.getString(1), currency, owner, selection.portfolioId(), currency);
        if (updated.isEmpty()) throw ApiProblem.badRequest("Unbekanntes Depot oder unbekannte Anzeigewährung.");
    }

    public record User(UUID id, String email, Role role, String portfolioId) {}
    record Login(User user, String token) {}
    private record Attempts(long since, int count) {}

    @Inject
    Accounts(DataSource database) {
        this.database = database;
    }

    record UserCreation(String email, String password, Role role) {}
    record UserUpdate(String email, Role role) {}

    Login register(String email, String password, String previousToken) {
        String normalized = email(email);
        String hash = passwordHash(password);
        return changeUsers(null, connection -> {
            Role role = firstAccount(connection) ? Role.ADMIN : Role.USER;
            return newSession(connection, insertUser(connection, normalized, hash, role), previousToken);
        });
    }

    User provision(UUID actor, UserCreation input) {
        if (input == null) throw ApiProblem.badRequest("User details are required.");
        String normalized = email(input.email());
        String hash = passwordHash(input.password());
        Role role = input.role() == null ? Role.USER : input.role();
        return changeUsers(actor, connection -> insertUser(connection, normalized, hash, role));
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw ApiProblem.badRequest("Use a password of 12 to 128 characters.");
        }
    }

    private static String passwordHash(String password) {
        validatePassword(password);
        return PasswordHash.create(password);
    }

    private static User insertUser(Connection connection, String email, String hash, Role role) throws SQLException {
        UUID id = UUID.randomUUID();
        User user = new User(id, email, role, "depot-" + id);
        update(connection, """
                INSERT INTO "user" (id, email, password_hash, role, portfolio_id) VALUES (?, ?, ?, ?, ?)
                """, id, email, hash, role.name(), user.portfolioId());
        update(connection, """
                INSERT INTO portfolio (id, name, base_currency_id, owner_id)
                VALUES (?, 'Trade Republic', resolve_currency('EUR'), ?)
                """, user.portfolioId(), id);
        return user;
    }

    private static final String USERS = """
            SELECT id, email, role, portfolio_id FROM "user"
            """;

    List<User> users(int offset, int limit, String query, Role role) {
        if (offset < 0 || limit < 1 || limit > 1000) throw ApiProblem.badRequest("Invalid user page.");
        String search = query == null ? "" : query.strip();
        if (search.length() > 320) throw ApiProblem.badRequest("Search term is too long.");
        return rows(database, USERS + """
                WHERE strpos(lower(email), lower(?)) > 0 AND role = coalesce(?, role)
                ORDER BY email LIMIT ? OFFSET ?
                """, Accounts::user, search, role == null ? null : role.name(), limit, offset);
    }

    User get(UUID id) {
        return withConnection(connection -> findUser(connection, id));
    }

    private static User findUser(Connection connection, UUID id) throws SQLException {
        try (var statement = query(connection, USERS + " WHERE id = ?", id);
             var result = statement.executeQuery()) {
            if (!result.next()) throw ApiProblem.notFound("User not found.");
            return user(result);
        }
    }

    User replace(UUID actor, UUID id, UserUpdate input) {
        if (actor.equals(id)) throw ApiProblem.forbidden("Cannot edit your own account here.");
        if (input == null || input.role() == null) throw ApiProblem.badRequest("Email and role are required.");
        String normalized = email(input.email());
        return changeUsers(actor, connection -> {
            User previous = findUser(connection, id);
            if (previous.email().equals(normalized) && previous.role() == input.role()) return previous;
            update(connection, "UPDATE \"user\" SET email = ?, role = ? WHERE id = ?", normalized, input.role().name(), id);
            update(connection, "DELETE FROM sessions WHERE user_id = ?", id);
            update(connection, "DELETE FROM access_token WHERE user_id = ?", id);
            return new User(id, normalized, input.role(), previous.portfolioId());
        });
    }

    void delete(UUID actor, UUID id) {
        if (actor.equals(id)) throw ApiProblem.forbidden("Cannot delete your own account.");
        changeUsers(actor, connection -> {
            User user = findUser(connection, id);
            // The default-portfolio FK is deferred. Any activity or extra portfolio blocks this transaction.
            update(connection, "DELETE FROM portfolio WHERE owner_id = ? AND id = ?", id, user.portfolioId());
            update(connection, "DELETE FROM \"user\" WHERE id = ?", id);
            return null;
        });
    }

    private <T> T changeUsers(UUID actor, Query<T> operation) {
        return withConnection(connection -> {
            connection.setAutoCommit(false);
            try {
                // Serialize first registration and admin changes. Two admins cannot demote each other concurrently.
                try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(930114256)")) {
                    lock.execute();
                }
                if (actor != null && findUser(connection, actor).role() != Role.ADMIN) {
                    throw ApiProblem.forbidden("Administrator access is required.");
                }
                T result = operation.run(connection);
                connection.commit();
                return result;
            } catch (SQLException error) {
                connection.rollback();
                if ("23505".equals(error.getSQLState())) throw ApiProblem.conflict("This email address is already registered.");
                if ("23503".equals(error.getSQLState())) throw ApiProblem.conflict("This account still owns data or is referenced by history.");
                throw error;
            } catch (RuntimeException error) {
                connection.rollback();
                throw error;
            }
        });
    }

    Login login(String email, String password, String previousToken) {
        String normalized = email(email);
        if (password == null || password.length() > 128) throw invalidLogin();
        return sessionTransaction(connection -> {
            User user;
            try (var statement = query(connection, """
                    SELECT id, email, role, portfolio_id, password_hash FROM "user" WHERE email = ? FOR SHARE
                    """, normalized);
                 var result = statement.executeQuery()) {
                boolean found = result.next();
                boolean valid = PasswordHash.matches(password, found ? result.getString("password_hash") : DUMMY_HASH);
                if (!found || !valid) throw invalidLogin();
                user = user(result);
            }
            return newSession(connection, user, previousToken);
        });
    }

    Login changePassword(User user, String session, String currentPassword, String newPassword) {
        validatePassword(newPassword);
        if (currentPassword == null || currentPassword.isEmpty() || currentPassword.length() > 128) {
            throw ApiProblem.badRequest("Provide your current password.");
        }
        if (currentPassword.equals(newPassword)) throw ApiProblem.badRequest("Choose a different password.");
        return sessionTransaction(connection -> {
            // Serialize against login and recheck the session in case it was revoked after authentication.
            try (var statement = query(connection, """
                    SELECT u.password_hash FROM "user" u JOIN sessions s ON s.user_id = u.id
                    WHERE u.id = ? AND s.token_hash = ? AND s.expires_at > now() FOR UPDATE
                    """, user.id(), tokenHash(session));
                 var result = statement.executeQuery()) {
                if (!result.next()) throw ApiProblem.unauthorized("Sign in to continue.");
                if (!PasswordHash.matches(currentPassword, result.getString("password_hash"))) {
                    throw ApiProblem.forbidden("Incorrect current password.");
                }
            }
            update(connection, """
                    UPDATE "user" SET password_hash = ? WHERE id = ?
                    """, PasswordHash.create(newPassword), user.id());
            update(connection, "DELETE FROM sessions WHERE user_id = ?", user.id());
            return newSession(connection, user, null);
        });
    }

    private Login sessionTransaction(Query<Login> operation) {
        return withConnection(connection -> {
            connection.setAutoCommit(false);
            try {
                Login login = operation.run(connection);
                connection.commit();
                return login;
            } catch (RuntimeException | SQLException error) {
                connection.rollback();
                throw error;
            }
        });
    }

    User findSession(String token) {
        byte[] hash = tokenHash(token);
        if (hash == null) return null;
        return withConnection(connection -> {
            try (var statement = connection.prepareStatement("""
                    SELECT u.id, u.email, u.role, u.portfolio_id
                      FROM sessions s JOIN "user" u ON u.id = s.user_id
                     WHERE s.token_hash = ? AND s.expires_at > now()
                    """)) {
                statement.setBytes(1, hash);
                try (var result = statement.executeQuery()) {
                    return result.next() ? user(result) : null;
                }
            }
        });
    }

    void logout(String token) {
        withConnection(connection -> {
            revoke(connection, token);
            return null;
        });
    }

    boolean ownsPortfolio(UUID owner, String portfolio) {
        return withConnection(connection -> {
            try (var statement = connection.prepareStatement("SELECT 1 FROM portfolio WHERE owner_id = ? AND id = ?")) {
                statement.setObject(1, owner);
                statement.setString(2, portfolio);
                try (var result = statement.executeQuery()) {
                    return result.next();
                }
            }
        });
    }

    synchronized void limitAttempts(String remote) {
        long now = System.nanoTime();
        attempts.entrySet().removeIf(item -> now - item.getValue().since() >= ATTEMPT_WINDOW);
        Attempts bucket = attempts.get(remote);
        if ((bucket == null && attempts.size() >= 1024) || (bucket != null && bucket.count() >= 30)) {
            throw ApiProblem.tooManyRequests("Too many authentication attempts. Try again in a few minutes.");
        }
        attempts.put(remote, bucket == null ? new Attempts(now, 1) : new Attempts(bucket.since(), bucket.count() + 1));
    }

    private Login newSession(Connection connection, User user, String previousToken) throws SQLException {
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(PasswordHash.randomBytes(32));
        try (var insert = connection.prepareStatement("""
                INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, now() + ? * interval '1 second')
                """)) {
            insert.setBytes(1, tokenHash(token));
            insert.setObject(2, user.id());
            insert.setInt(3, SESSION_SECONDS);
            insert.executeUpdate();
        }
        revoke(connection, previousToken);
        try (var delete = connection.prepareStatement("DELETE FROM sessions WHERE expires_at <= now()")) {
            delete.executeUpdate();
        }
        return new Login(user, token);
    }

    private static void revoke(Connection connection, String token) throws SQLException {
        byte[] hash = tokenHash(token);
        if (hash == null) return;
        try (var delete = connection.prepareStatement("DELETE FROM sessions WHERE token_hash = ?")) {
            delete.setBytes(1, hash);
            delete.executeUpdate();
        }
    }

    private static byte[] tokenHash(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return null;
        return digest(token);
    }

    static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is not available", error);
        }
    }

    private static boolean firstAccount(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM \"user\" LIMIT 1");
             var result = statement.executeQuery()) {
            return !result.next();
        }
    }

    static User user(ResultSet result) throws SQLException {
        return new User(result.getObject("id", UUID.class), result.getString("email"),
                Role.valueOf(result.getString("role")), result.getString("portfolio_id"));
    }

    private static String email(String input) {
        String value = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        if (value.length() > 254 || !value.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9.-]+\\.[a-z0-9-]+")) {
            throw ApiProblem.badRequest("Enter a valid email address.");
        }
        return value;
    }

    private static ApiProblem invalidLogin() {
        return ApiProblem.unauthorized("Invalid email or password.");
    }

    @FunctionalInterface
    private interface Query<T> { T run(Connection connection) throws SQLException; }

    private <T> T withConnection(Query<T> query) {
        try (var connection = database.getConnection()) {
            return query.run(connection);
        } catch (SQLException error) {
            throw new IllegalStateException("Account database operation failed", error);
        }
    }
}
