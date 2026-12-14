package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.RequestScoped;
import java.util.UUID;

@RequestScoped
public class AccountContext {
    private Accounts.User user;

    void authenticate(Accounts.User user) {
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
        if (user().role() != Accounts.Role.ADMIN) {
            throw ApiProblem.forbidden("Administrator access is required.");
        }
    }
}
