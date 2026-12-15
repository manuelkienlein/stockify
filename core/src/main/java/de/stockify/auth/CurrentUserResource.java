package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/api/v1/users/me")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class CurrentUserResource {
    @Inject Accounts accounts;
    @Inject AccountContext account;
    @Inject SessionCookies cookies;

    @GET @Path("portfolio")
    public Accounts.PortfolioPreferences portfolio() {
        return accounts.portfolio(account.ownerId());
    }

    @PUT @Path("portfolio")
    public void selectPortfolio(Accounts.PortfolioSelection selection) {
        accounts.selectPortfolio(account.ownerId(), selection);
    }

    public record PasswordChange(String currentPassword, String newPassword) {}

    @TokenAccess
    @GET
    public Accounts.User me() {
        return account.user();
    }

    @PUT @Path("password")
    public RestResponse<Void> changePassword(PasswordChange body, @CookieParam(SessionCookies.NAME) String token) {
        var user = account.user();
        accounts.limitAttempts("password:" + user.id());
        if (body == null) throw ApiProblem.badRequest("Current and new password are required.");
        var login = accounts.changePassword(user, token, body.currentPassword(), body.newPassword());
        return RestResponse.ResponseBuilder.<Void>noContent().cookie(cookies.issue(login)).build();
    }
}
