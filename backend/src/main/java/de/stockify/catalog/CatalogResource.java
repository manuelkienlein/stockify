package de.stockify.catalog;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.marketdata.MarketModels.Page;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.catalog.CatalogService.*;
import static de.stockify.catalog.InstrumentMappingService.*;
import static de.stockify.catalog.ReferenceDataRepository.*;
import static de.stockify.catalog.ValuationRepository.*;

@TokenAccess(TokenAccess.Area.CATALOG)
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

    @GET @Path("instruments")
    public Page<Profile> profiles(@QueryParam("q") String query,
                                  @QueryParam("offset") @DefaultValue("0") int offset,
                                  @QueryParam("limit") @DefaultValue("100") int limit) {
        return store.profiles(query, offset, limit);
    }

    @DELETE @Path("instruments/{id}")
    public void delete(@PathParam("id") String id) {
        account.requireAdmin();
        store.delete(id);
    }

    @GET
    @Path("instruments/{id}")
    public Profile profile(@PathParam("id") String id) {
        return store.profile(MarketValidation.instrumentId(id));
    }

    @POST @Path("instruments")
    public RestResponse<Profile> createProfile(Profile input, @Context UriInfo uri) {
        account.requireAdmin();
        if (input == null || input.instrument() == null) throw ApiProblem.badRequest("Instrument required.");
        String id = MarketValidation.instrumentId(input.instrument().id());
        store.save(id, input, true);
        var location = uri.getAbsolutePathBuilder().path(id).build();
        return RestResponse.ResponseBuilder.<Profile>created(location).entity(store.profile(id)).build();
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
    @Path("pending-identifiers")
    public List<Identifier> pending() {
        account.requireAdmin();
        return mappings.pending();
    }

    @POST @Path("instruments/{id}/identifier-mappings")
    public void resolve(@PathParam("id") String id, Identifier item) {
        account.requireAdmin();
        mappings.resolve(id, item);
    }
}
