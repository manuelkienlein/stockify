package de.stockify.market;

import de.stockify.auth.AccountContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import static de.stockify.market.CatalogStore.*;

@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CatalogResource {

    @Inject
    CatalogStore store;

    @Inject
    MarketSync sync;

    @Inject
    AccountContext account;

    @GET
    @Path("instruments/{id}")
    public Profile profile(@PathParam("id") String id) {
        return store.profile(id);
    }

    @POST
    @Path("instruments/{id}")
    public void create(@PathParam("id") String id, Profile input) {
        account.requireAdmin();
        store.save(id, input, true);
    }

    @PUT
    @Path("instruments/{id}")
    public void edit(@PathParam("id") String id, Profile input) {
        account.requireAdmin();
        store.save(id, input, false);
    }

    @GET
    @Path("instruments/{id}/valuations")
    public List<Valuation> history(@PathParam("id") String id) {
        return store.valuations(id);
    }

    @POST
    @Path("instruments/{id}/valuations")
    public void valuation(@PathParam("id") String id, Valuation input) {
        account.requireAdmin();
        store.valuation(id, input);
    }

    @GET
    @Path("organizations")
    public List<Organization> organizations() {
        return store.organizations();
    }

    @POST
    @Path("instruments/{id}/sync")
    public MarketSync.Run sync(@PathParam("id") String id) {
        account.requireAdmin();
        return sync.runConfigured(id);
    }

    @GET
    @Path("pending-identifiers")
    public List<Identifier> pending() {
        account.requireAdmin();
        return store.pending();
    }

    @POST
    @Path("instruments/{id}/resolve")
    public void resolve(@PathParam("id") String id, Identifier item) {
        account.requireAdmin();
        store.resolve(id, item);
    }

    @GET
    @Path("legacy-prices")
    public List<LegacyPrice> legacy() {
        account.requireAdmin();
        return store.legacy();
    }

    @POST
    @Path("legacy-prices/{id}/publish")
    public void publish(@PathParam("id") long id) {
        account.requireAdmin();
        store.publish(id);
    }
}
