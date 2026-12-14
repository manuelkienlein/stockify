package de.stockify.auth;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.auth.AccessTokens.*;

@Path("/api/v1/users/me/access-tokens")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AccessTokenResource {
    @Inject AccountContext account;
    @Inject AccessTokens tokens;

    @GET
    public List<AccessToken> list() {
        return tokens.list(account.ownerId());
    }

    @GET @Path("{tokenId}")
    public AccessToken get(@PathParam("tokenId") UUID id) {
        return tokens.get(account.ownerId(), id);
    }

    @POST
    public RestResponse<IssuedToken> create(TokenInput input, @Context UriInfo uri) {
        var issued = tokens.issue(account.user(), input);
        var location = uri.getAbsolutePathBuilder().path(issued.token().id().toString()).build();
        return RestResponse.ResponseBuilder.<IssuedToken>created(location).entity(issued).build();
    }

    @DELETE @Path("{tokenId}")
    public void revoke(@PathParam("tokenId") UUID id) {
        tokens.revoke(account.ownerId(), id);
    }
}
