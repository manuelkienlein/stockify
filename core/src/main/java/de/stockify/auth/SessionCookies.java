package de.stockify.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.NewCookie;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class SessionCookies {
    static final String NAME = "stockify_session";

    @ConfigProperty(name = "stockify.auth.secure-cookie") boolean secureCookie;

    NewCookie issue(Accounts.Login login) {
        return cookie(login.token(), Accounts.SESSION_SECONDS);
    }

    NewCookie expired() {
        return cookie("", 0);
    }

    private NewCookie cookie(String token, int maxAge) {
        return new NewCookie.Builder(NAME).value(token).path("/").maxAge(maxAge)
                .httpOnly(true).secure(secureCookie).sameSite(NewCookie.SameSite.LAX).build();
    }
}
