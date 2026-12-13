package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/api/v1")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    static final String COOKIE = "stockify_session";

    @Inject Accounts accounts;
    @Inject AccountContext account;
    @Inject RoutingContext routing;
    @Context UriInfo uri;
    @ConfigProperty(name = "stockify.auth.secure-cookie") boolean secureCookie;

    public record Credentials(String email, String password) {}

    @PublicSessionEndpoint
    @POST @Path("registrations")
    public RestResponse<Accounts.User> register(Credentials body, @CookieParam(COOKIE) String previousToken) {
        checkAttempt(body);
        return session(accounts.register(body.email(), body.password(), previousToken), "users/me");
    }

    @PublicSessionEndpoint
    @POST @Path("sessions")
    public RestResponse<Accounts.User> login(Credentials body, @CookieParam(COOKIE) String previousToken) {
        checkAttempt(body);
        return session(accounts.login(body.email(), body.password(), previousToken), "sessions/current");
    }

    @GET @Path("sessions/current")
    public Accounts.User currentSession() {
        return account.user();
    }

    @PublicSessionEndpoint
    @DELETE @Path("sessions/current")
    public RestResponse<Void> logout(@CookieParam(COOKIE) String token) {
        accounts.logout(token);
        return RestResponse.ResponseBuilder.<Void>noContent().cookie(cookie("", 0)).build();
    }

    private void checkAttempt(Credentials body) {
        accounts.limitAttempts(routing.request().remoteAddress().host());
        if (body == null) throw ApiProblem.badRequest("Email and password are required.");
    }

    private RestResponse<Accounts.User> session(Accounts.Login login, String resource) {
        var location = uri.getBaseUriBuilder().path(AuthResource.class).path(resource).build();
        return RestResponse.ResponseBuilder.<Accounts.User>created(location).entity(login.user())
                .cookie(cookie(login.token(), Accounts.SESSION_SECONDS)).build();
    }

    private NewCookie cookie(String token, int maxAge) {
        return new NewCookie.Builder(COOKIE).value(token).path("/").maxAge(maxAge)
                .httpOnly(true).secure(secureCookie).sameSite(NewCookie.SameSite.LAX).build();
    }
}
