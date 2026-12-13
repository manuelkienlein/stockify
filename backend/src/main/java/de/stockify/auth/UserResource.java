package de.stockify.auth;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.auth.Accounts.*;

@TokenAccess(TokenAccess.Area.USERS)
@Path("/api/v1/users")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class UserResource {
    @Inject Accounts accounts;
    @Inject AccountContext account;

    @TokenAccess(TokenAccess.Area.IDENTITY)
    @GET @Path("me")
    public Accounts.User me() {
        return account.user();
    }

    @GET
    public List<User> list(@QueryParam("limit") @DefaultValue("100") int limit,
                           @QueryParam("offset") @DefaultValue("0") int offset) {
        account.requireUserAdmin();
        return accounts.users(offset, limit);
    }

    @POST
    public RestResponse<User> create(UserCreation input, @Context UriInfo uri) {
        account.requireUserAdmin();
        User user = accounts.provision(account.ownerId(), input);
        var location = uri.getAbsolutePathBuilder().path(user.id().toString()).build();
        return RestResponse.ResponseBuilder.<User>created(location).entity(user).build();
    }

    @GET @Path("{userId:[0-9a-fA-F-]+}")
    public User get(@PathParam("userId") UUID id) {
        account.requireUserAdmin();
        return accounts.get(id);
    }

    @PUT @Path("{userId:[0-9a-fA-F-]+}")
    public User replace(@PathParam("userId") UUID id, UserUpdate input) {
        account.requireUserAdmin();
        return accounts.replace(account.ownerId(), id, input);
    }

    @DELETE @Path("{userId:[0-9a-fA-F-]+}")
    public void delete(@PathParam("userId") UUID id) {
        account.requireUserAdmin();
        accounts.delete(account.ownerId(), id);
    }
}
