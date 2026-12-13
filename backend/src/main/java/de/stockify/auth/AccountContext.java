package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.RequestScoped;
import java.util.UUID;

@RequestScoped
public class AccountContext {
    private Accounts.User user;

    private AccessTokens.TokenScope scope;

    void authenticate(Accounts.User user, AccessTokens.TokenScope scope) {
        this.scope = scope;
        this.user = user;
    }

    Accounts.User user() {
        if (user == null) throw ApiProblem.unauthorized("Sign in to continue.");
        return user;
    }

    public UUID ownerId() {
        return user().id();
    }

    public void requireAdmin() {
        requireAdmin(AccessTokens.TokenScope.CATALOG_WRITE);
    }

    void requireUserAdmin() {
        requireAdmin(AccessTokens.TokenScope.USER_ADMIN);
    }

    private void requireAdmin(AccessTokens.TokenScope allowed) {
        if (user().role() != Accounts.Role.ADMIN || scope != null && scope != allowed) {
            throw ApiProblem.forbidden("Administrator access is required.");
        }
    }
}
