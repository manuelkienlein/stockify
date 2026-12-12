package de.stockify.catalog;

import de.stockify.auth.AccountContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.List;

import static de.stockify.catalog.CatalogService.*;
import static de.stockify.catalog.InstrumentMappingService.*;
import static de.stockify.catalog.ReferenceDataRepository.*;
import static de.stockify.catalog.ValuationRepository.*;

@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CatalogResource {

    private final CatalogService store;

    private final ValuationRepository valuations;
    private final ReferenceDataRepository references;
    private final InstrumentMappingService mappings;

    private final AccountContext account;

    @Inject
    public CatalogResource(CatalogService store, ValuationRepository valuations, ReferenceDataRepository references, InstrumentMappingService mappings, AccountContext account) {
        this.store = store;
        this.valuations = valuations;
        this.references = references;
        this.mappings = mappings;
        this.account = account;
    }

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
        return valuations.valuations(id);
    }

    @POST
    @Path("instruments/{id}/valuations")
    public void valuation(@PathParam("id") String id, Valuation input) {
        account.requireAdmin();
        valuations.valuation(id, input);
    }

    @GET @Path("references")
    public References references() {
        return references.references();
    }

    @GET
    @Path("organizations")
    public List<Organization> organizations() {
        return references.organizations();
    }

    @GET
    @Path("pending-identifiers")
    public List<Identifier> pending() {
        account.requireAdmin();
        return mappings.pending();
    }

    @POST
    @Path("instruments/{id}/resolve")
    public void resolve(@PathParam("id") String id, Identifier item) {
        account.requireAdmin();
        mappings.resolve(id, item);
    }

}
