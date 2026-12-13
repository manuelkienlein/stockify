package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.auth.AccessTokens.TokenScope.*;
import static de.stockify.auth.TokenAccess.Area.*;
import static org.junit.jupiter.api.Assertions.*;

class AccessTokensTest {
    private final Accounts.User user = new Accounts.User(UUID.randomUUID(), "test@example.test", Accounts.Role.USER, "book");
    private final AccessTokens tokens = new AccessTokens(null);

    @Test
    void scopesSeparateCatalogAndPrivateLedger() {
        assertTrue(READ_ONLY.allows(PORTFOLIO, true));
        assertFalse(READ_ONLY.allows(PORTFOLIO, false));
        assertFalse(READ_ONLY.allows(CATALOG, false));
        assertTrue(PORTFOLIO_WRITE.allows(CATALOG, true));
        assertFalse(PORTFOLIO_WRITE.allows(CATALOG, false));
        assertTrue(PORTFOLIO_WRITE.allows(PORTFOLIO, false));
        assertTrue(CATALOG_WRITE.allows(CATALOG, false));
        assertFalse(CATALOG_WRITE.allows(PORTFOLIO, true));
        assertFalse(CATALOG_WRITE.allows(PORTFOLIO, false));
    }

    @Test
    void userAdministrationIsSeparateFromCatalogAndPortfolioAccess() {
        for (var scope : AccessTokens.TokenScope.values()) {
            assertTrue(scope.allows(IDENTITY, true));
            for (boolean read : new boolean[]{true, false}) {
                assertEquals(scope == USER_ADMIN, scope.allows(USERS, read));
            }
        }
        for (var area : new TokenAccess.Area[]{READ, CATALOG, PORTFOLIO}) {
            assertFalse(USER_ADMIN.allows(area, true));
            assertFalse(USER_ADMIN.allows(area, false));
        }
        var admin = new Accounts.User(user.id(), user.email(), Accounts.Role.ADMIN, user.portfolioId());
        var context = new AccountContext();
        context.authenticate(admin, CATALOG_WRITE);
        assertThrows(ApiProblem.class, context::requireUserAdmin);
        context.authenticate(admin, USER_ADMIN);
        assertDoesNotThrow(context::requireUserAdmin);
        assertThrows(ApiProblem.class, context::requireAdmin);
        context.authenticate(admin, null);
        assertDoesNotThrow(context::requireUserAdmin);
        context.authenticate(user, USER_ADMIN);
        assertThrows(ApiProblem.class, context::requireUserAdmin);
        assertEquals(403, assertThrows(ApiProblem.class, () ->
                tokens.issue(user, new AccessTokens.TokenInput("Users", USER_ADMIN, 30))).status());
    }

    @Test
    void rejectSelfModificationAndInvalidInputBeforePersistence() {
        var accounts = new Accounts(null);
        var demotion = new Accounts.UserUpdate("admin@example.test", Accounts.Role.USER);
        assertEquals(403, assertThrows(ApiProblem.class, () -> accounts.replace(user.id(), user.id(), demotion)).status());
        assertEquals(403, assertThrows(ApiProblem.class, () -> accounts.delete(user.id(), user.id())).status());
        assertEquals(400, assertThrows(ApiProblem.class, () -> accounts.users(0, 1001)).status());
        assertEquals(400, assertThrows(ApiProblem.class, () -> accounts.users(-1, 10)).status());
        assertEquals(400, assertThrows(ApiProblem.class, () ->
                accounts.replace(user.id(), UUID.randomUUID(), new Accounts.UserUpdate(user.email(), null))).status());
        assertEquals(400, assertThrows(ApiProblem.class, () ->
                accounts.provision(user.id(), new Accounts.UserCreation(user.email(), "short", null))).status());
    }

    @Test
    void adminRightsAlsoRequireTheCorrectTokenScope() {
        var admin = new Accounts.User(user.id(), user.email(), Accounts.Role.ADMIN, user.portfolioId());
        var context = new AccountContext();
        context.authenticate(admin, READ_ONLY);
        assertEquals(403, assertThrows(ApiProblem.class, context::requireAdmin).status());
        context.authenticate(admin, PORTFOLIO_WRITE);
        assertThrows(ApiProblem.class, context::requireAdmin);
        context.authenticate(admin, null);
        assertDoesNotThrow(context::requireAdmin);
        context.authenticate(admin, CATALOG_WRITE);
        assertDoesNotThrow(context::requireAdmin);
        context.authenticate(user, CATALOG_WRITE);
        assertThrows(ApiProblem.class, context::requireAdmin);
    }

    @Test
    void invalidTokenRequestsFailBeforePersistence() {
        assertEquals(403, assertThrows(ApiProblem.class, () ->
                tokens.issue(user, new AccessTokens.TokenInput("Feed", CATALOG_WRITE, 30))).status());
        for (var input : new AccessTokens.TokenInput[]{
                null, new AccessTokens.TokenInput(" ", null, null),
                new AccessTokens.TokenInput("x".repeat(81), null, 1),
                new AccessTokens.TokenInput("Batch", READ_ONLY, 0),
                new AccessTokens.TokenInput("Batch", READ_ONLY, 366)}) {
            assertEquals(400, assertThrows(ApiProblem.class, () -> tokens.issue(user, input)).status());
        }
    }

    @Test
    void sessionIdentifiersAreNotAcceptedAsBearerTokens() {
        String session = "a".repeat(43);
        for (String invalid : new String[]{"", "Bearer " + session, "Basic stockify_" + session,
                "Bearer stockify_" + session + ", extra", "Bearer stockify_"}) {
            assertEquals(401, assertThrows(ApiProblem.class, () -> tokens.authenticate(invalid)).status());
        }
    }
}
