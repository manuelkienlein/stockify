package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
class Accounts {
    static final int SESSION_SECONDS = 7 * 24 * 60 * 60;
    private static final String DUMMY_HASH = "AAAAAAAAAAAAAAAAAAAAAA.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final long ATTEMPT_WINDOW = TimeUnit.MINUTES.toNanos(5);

    private final DataSource database;
    private final LinkedHashMap<String, Attempts> attempts = new LinkedHashMap<>();

    enum Role { USER, ADMIN }

    public record User(UUID id, String email, Role role, String portfolioId) {}
    record Login(User user, String token) {}
    private record Attempts(long since, int count) {}

    @Inject
    Accounts(DataSource database) {
        this.database = database;
    }

    Login register(String email, String password, String previousToken) {
        String normalized = email(email);
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw ApiProblem.badRequest("Use a password of 12 to 128 characters.");
        }
        String hash = PasswordHash.create(password);
        return withConnection(connection -> {
            connection.setAutoCommit(false);
            try {
                // Exactly one account becomes the initial administrator, even with concurrent signups.
                try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(930114256)")) {
                    lock.execute();
                }
                boolean first = firstAccount(connection);
                var id = UUID.randomUUID();
                var user = new User(id, normalized, first ? Role.ADMIN : Role.USER, "depot-" + id);
                try (var insert = connection.prepareStatement("""
                        INSERT INTO stockify_user (id, email, password_hash, role, portfolio_id)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT (email) DO NOTHING
                        """)) {
                    insert.setObject(1, id);
                    insert.setString(2, normalized);
                    insert.setString(3, hash);
                    insert.setString(4, user.role().name());
                    insert.setString(5, user.portfolioId());
                    if (insert.executeUpdate() == 0) throw ApiProblem.conflict("This email address is already registered.");
                }
                try (var portfolio = connection.prepareStatement("""
                        INSERT INTO portfolio (id, name, base_currency, owner_id) VALUES (?, 'Trade Republic', 'EUR', ?)
                        """)) {
                    portfolio.setString(1, user.portfolioId());
                    portfolio.setObject(2, id);
                    portfolio.executeUpdate();
                }
                Login login = newSession(connection, user, previousToken);
                connection.commit();
                return login;
            } catch (RuntimeException | SQLException error) {
                connection.rollback();
                throw error;
            }
        });
    }

    Login login(String email, String password, String previousToken) {
        String normalized = email(email);
        if (password == null || password.length() > 128) throw invalidLogin();
        return withConnection(connection -> {
            connection.setAutoCommit(false);
            try {
                User user;
                try (var statement = connection.prepareStatement("""
                        SELECT id, email, role, portfolio_id, password_hash FROM stockify_user WHERE email = ?
                        """)) {
                    statement.setString(1, normalized);
                    try (var result = statement.executeQuery()) {
                        boolean found = result.next();
                        boolean valid = PasswordHash.matches(password, found ? result.getString("password_hash") : DUMMY_HASH);
                        if (!found || !valid) throw invalidLogin();
                        user = user(result);
                    }
                }
                Login login = newSession(connection, user, previousToken);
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
                      FROM stockify_session s JOIN stockify_user u ON u.id = s.user_id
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
                INSERT INTO stockify_session (token_hash, user_id, expires_at) VALUES (?, ?, now() + ? * interval '1 second')
                """)) {
            insert.setBytes(1, tokenHash(token));
            insert.setObject(2, user.id());
            insert.setInt(3, SESSION_SECONDS);
            insert.executeUpdate();
        }
        revoke(connection, previousToken);
        try (var delete = connection.prepareStatement("DELETE FROM stockify_session WHERE expires_at <= now()")) {
            delete.executeUpdate();
        }
        return new Login(user, token);
    }

    private static void revoke(Connection connection, String token) throws SQLException {
        byte[] hash = tokenHash(token);
        if (hash == null) return;
        try (var delete = connection.prepareStatement("DELETE FROM stockify_session WHERE token_hash = ?")) {
            delete.setBytes(1, hash);
            delete.executeUpdate();
        }
    }

    private static byte[] tokenHash(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return null;
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is not available", error);
        }
    }

    private static boolean firstAccount(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM stockify_user LIMIT 1");
             var result = statement.executeQuery()) {
            return !result.next();
        }
    }

    private static User user(ResultSet result) throws SQLException {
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
