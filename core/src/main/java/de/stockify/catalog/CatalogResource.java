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

@TokenAccess
@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CatalogResource {

    private final CatalogService store;

    private final ValuationRepository valuations;
    private final FeedRepository feeds;
    private final ReferenceDataRepository references;
    private final InstrumentMappingService mappings;

    private final AccountContext account;

    @Inject
    public CatalogResource(CatalogService store, ValuationRepository valuations, ReferenceDataRepository references,
                           InstrumentMappingService mappings, FeedRepository feeds, AccountContext account) {
        this.store = store;
        this.valuations = valuations;
        this.feeds = feeds;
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

    @GET @Path("instruments/{id}/price-feeds")
    public List<FeedRepository.PriceFeed> priceFeeds(@PathParam("id") String id) {
        return feeds.priceFeeds(MarketValidation.instrumentId(id));
    }

    public record PriceFeedPreference(String feedId) {}

    @PUT @Path("instruments/{id}/preferred-price-feed")
    public void prefer(@PathParam("id") String id, PriceFeedPreference input) {
        account.requireAdmin();
        if (input == null || input.feedId() == null || !input.feedId().matches("[1-9][0-9]{0,18}"))
            throw ApiProblem.badRequest("Invalid price feed ID.");
        try {
            feeds.prefer(MarketValidation.instrumentId(id), Long.parseLong(input.feedId()));
        } catch (NumberFormatException e) {
            throw ApiProblem.badRequest("Invalid price feed ID.");
        }
    }

    @DELETE @Path("instruments/{id}/preferred-price-feed")
    public void resetPreference(@PathParam("id") String id) {
        account.requireAdmin();
        feeds.prefer(MarketValidation.instrumentId(id), null);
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

    @GET @Path("import-matches")
    public List<ImportMatch> matches() {
        account.requireAdmin();
        return mappings.matches();
    }

    @POST @Path("import-matches")
    public int assignMatches(List<ImportMatch> matches) {
        account.requireAdmin();
        return mappings.assignMatches(matches);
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
