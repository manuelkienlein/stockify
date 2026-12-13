package de.stockify.catalog;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.catalog.Organizations.*;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/catalog/organizations")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class OrganizationResource {
    @Inject Organizations organizations;
    @Inject AccountContext account;

    @GET
    public List<Organization> list() {
        return organizations.list();
    }

    @GET @Path("{id}")
    public Organization get(@PathParam("id") UUID id) {
        return organizations.get(id);
    }

    @POST
    public RestResponse<Organization> create(OrganizationInput input, @Context UriInfo uri) {
        account.requireAdmin();
        Organization issuer = organizations.save(null, input);
        var location = uri.getAbsolutePathBuilder().path(issuer.id().toString()).build();
        return RestResponse.ResponseBuilder.<Organization>created(location).entity(issuer).build();
    }

    @PUT @Path("{id}")
    public Organization replace(@PathParam("id") UUID id, OrganizationInput input) {
        account.requireAdmin();
        return organizations.save(id, input);
    }

    @DELETE @Path("{id}")
    public void delete(@PathParam("id") UUID id) {
        account.requireAdmin();
        organizations.delete(id);
    }
}
