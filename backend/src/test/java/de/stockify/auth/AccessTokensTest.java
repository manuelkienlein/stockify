package de.stockify.auth;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.shared.ApiProblem;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccessTokensTest {
    private final Accounts.User user = new Accounts.User(UUID.randomUUID(), "test@example.test", Accounts.Role.USER, "book");
    private final AccessTokens tokens = new AccessTokens(null);

    @Test
    void allNewKeysDefaultToUserAndOnlyAdministratorsCanOptIntoAdmin() {
        var standard = new AccessTokens.TokenInput("Service", null, 30, null);
        var elevated = new AccessTokens.TokenInput("Service", Accounts.Role.ADMIN, 30, null);
        for (var owner : Accounts.Role.values()) assertEquals(Accounts.Role.USER, standard.requestedRole(owner));
        assertEquals(Accounts.Role.ADMIN, elevated.requestedRole(Accounts.Role.ADMIN));
        assertEquals(403, assertThrows(ApiProblem.class, () -> tokens.issue(user, elevated)).status());

        var explicitUser = new AccessTokens.TokenInput("Service", Accounts.Role.USER, 30, null);
        assertEquals(Accounts.Role.USER, explicitUser.requestedRole(Accounts.Role.ADMIN));
    }

    @Test
    void lifetimeDefaultsToThirtyDaysAndOnlyExplicitUnlimitedKeysHaveNoExpiry() throws Exception {
        var mapper = new ObjectMapper();
        assertEquals("P30D", mapper.readValue("{\"name\":\"CI\"}", AccessTokens.TokenInput.class).expiryInterval());
        for (String period : new String[]{"P7D", "P30D", "P90D", "P1Y", "P3Y", "P5Y", "UNLIMITED"}) {
            var input = mapper.readValue("{\"name\":\"CI\",\"lifetime\":\"" + period + "\"}", AccessTokens.TokenInput.class);
            assertEquals(period.equals("UNLIMITED") ? null : period, input.expiryInterval());
        }
        for (String invalid : new String[]{"6", "\"6\"", "\"P0D\"", "\"P10Y\""}) {
            assertThrows(JsonMappingException.class, () -> mapper.readValue(
                    "{\"name\":\"CI\",\"lifetime\":" + invalid + "}", AccessTokens.TokenInput.class));
        }
    }

    @Test
    void customDayCountsRemainAvailableButCannotBeCombinedWithLifetime() {
        var custom = new AccessTokens.TokenInput("CI", null, 45, null);
        assertEquals("P45D", custom.expiryInterval());
        var ambiguous = new AccessTokens.TokenInput("CI", null, 30, AccessTokens.TokenLifetime.UNLIMITED);
        assertEquals(400, assertThrows(ApiProblem.class, ambiguous::expiryInterval).status());
    }

    @Test
    void adminOperationsCheckTheEffectiveRole() {
        var context = new AccountContext();
        assertEquals(401, assertThrows(ApiProblem.class, context::requireAdmin).status());
        context.authenticate(user);
        assertEquals(403, assertThrows(ApiProblem.class, context::requireAdmin).status());
        context.authenticate(new Accounts.User(user.id(), user.email(), Accounts.Role.ADMIN, user.portfolioId()));
        assertDoesNotThrow(context::requireAdmin);
    }

    @Test
    void unknownTokenFieldsAreRejected() {
        var mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertThrows(JsonMappingException.class, () -> mapper.readValue("""
                {"name":"CI","roles":["ADMIN"]}
                """, AccessTokens.TokenInput.class));
    }

    @Test
    void onlyAnExplicitAdminRoleNameCanGrantAdminAccess() throws Exception {
        var mapper = new ObjectMapper();
        for (String value : new String[]{"1", "\"1\"", "\"ROOT\""}) {
            assertThrows(JsonMappingException.class, () -> mapper.readValue(
                    "{\"name\":\"CI\",\"role\":" + value + "}", AccessTokens.TokenInput.class));
        }
        var input = mapper.readValue("""
                {"name":"CI","role":"ADMIN"}
                """, AccessTokens.TokenInput.class);
        assertEquals(Accounts.Role.ADMIN, input.requestedRole(Accounts.Role.ADMIN));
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
    void passwordChangeRequiresBothPasswordsAndANewValue() {
        var accounts = new Accounts(null);
        String current = "valid-old-password";
        for (String invalid : new String[]{null, "", "x".repeat(129)}) {
            assertEquals(400, assertThrows(ApiProblem.class, () ->
                    accounts.changePassword(user, null, invalid, "valid-new-password")).status());
        }
        for (String invalid : new String[]{null, "x".repeat(11), "x".repeat(129), current}) {
            assertEquals(400, assertThrows(ApiProblem.class, () ->
                    accounts.changePassword(user, null, current, invalid)).status());
        }
    }

    @Test
    void invalidTokenRequestsFailBeforePersistence() {
        for (var input : new AccessTokens.TokenInput[]{
                null, new AccessTokens.TokenInput(" ", null, null, null),
                new AccessTokens.TokenInput("x".repeat(81), null, 1, null),
                new AccessTokens.TokenInput("Batch", Accounts.Role.USER, 0, null),
                new AccessTokens.TokenInput("Batch", Accounts.Role.USER, 366, null)}) {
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
