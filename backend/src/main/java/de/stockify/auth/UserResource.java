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

@TokenAccess
@Path("/api/v1/users")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class UserResource {
    @Inject Accounts accounts;
    @Inject AccountContext account;

    @GET
    public List<User> list(@QueryParam("limit") @DefaultValue("100") int limit,
                           @QueryParam("offset") @DefaultValue("0") int offset,
                           @QueryParam("q") String query, @QueryParam("role") Role role) {
        account.requireAdmin();
        return accounts.users(offset, limit, query, role);
    }

    @POST
    public RestResponse<User> create(UserCreation input, @Context UriInfo uri) {
        account.requireAdmin();
        User user = accounts.provision(account.ownerId(), input);
        var location = uri.getAbsolutePathBuilder().path(user.id().toString()).build();
        return RestResponse.ResponseBuilder.<User>created(location).entity(user).build();
    }

    @GET @Path("{userId:[0-9a-fA-F-]+}")
    public User get(@PathParam("userId") UUID id) {
        account.requireAdmin();
        return accounts.get(id);
    }

    @PUT @Path("{userId:[0-9a-fA-F-]+}")
    public User replace(@PathParam("userId") UUID id, UserUpdate input) {
        account.requireAdmin();
        return accounts.replace(account.ownerId(), id, input);
    }

    @DELETE @Path("{userId:[0-9a-fA-F-]+}")
    public void delete(@PathParam("userId") UUID id) {
        account.requireAdmin();
        accounts.delete(account.ownerId(), id);
    }
}
