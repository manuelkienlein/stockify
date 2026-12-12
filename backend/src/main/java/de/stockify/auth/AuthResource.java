package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Path("/api/v1/auth")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    static final String COOKIE = "stockify_session";

    @Inject Accounts accounts;
    @Inject AccountContext account;
    @Inject RoutingContext routing;
    @ConfigProperty(name = "stockify.auth.secure-cookie") boolean secureCookie;

    public record Credentials(String email, String password) {}

    @PublicSessionEndpoint
    @POST
    @Path("/register")
    public Response register(Credentials body, @CookieParam(COOKIE) String previousToken) {
        checkAttempt(body);
        return session(Response.Status.CREATED, accounts.register(body.email(), body.password(), previousToken));
    }

    @PublicSessionEndpoint
    @POST
    @Path("/login")
    public Response login(Credentials body, @CookieParam(COOKIE) String previousToken) {
        checkAttempt(body);
        return session(Response.Status.OK, accounts.login(body.email(), body.password(), previousToken));
    }

    @GET
    @Path("/me")
    public Accounts.User me() {
        return account.user();
    }

    @PublicSessionEndpoint
    @POST
    @Path("/logout")
    public Response logout(@CookieParam(COOKIE) String token) {
        accounts.logout(token);
        return Response.noContent().cookie(cookie("", 0)).build();
    }

    private void checkAttempt(Credentials body) {
        accounts.limitAttempts(routing.request().remoteAddress().host());
        if (body == null) throw ApiProblem.badRequest("Email and password are required.");
    }

    private Response session(Response.Status status, Accounts.Login login) {
        return Response.status(status).entity(login.user()).cookie(cookie(login.token(), Accounts.SESSION_SECONDS)).build();
    }

    private NewCookie cookie(String token, int maxAge) {
        return new NewCookie.Builder(COOKIE).value(token).path("/").maxAge(maxAge)
                .httpOnly(true).secure(secureCookie).sameSite(NewCookie.SameSite.LAX).build();
    }
}
