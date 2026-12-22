package de.stockify.synchronization;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.stockify.auth.AccountContext;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.List;

/** Global operations require an interactive Stockify admin session and an explicit upstream key. */
@Path("/api/v1/admin/market-data/management")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class MarketDataManagementResource {
    private final AccountContext account;
    private final MarketDataClient client;

    @Inject
    MarketDataManagementResource(AccountContext account, MarketDataClient client) {
        this.account = account;
        this.client = client;
    }

    private void authorize() {
        account.requireAdmin();
        if (!client.canManage()) throw ApiProblem.forbidden("Market-Data-Verwaltung ist nicht konfiguriert.");
    }

    private static long positive(long id) {
        if (id <= 0) throw ApiProblem.badRequest("Ungültige Market-Data-ID.");
        return id;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record RemoteOrganization(long id, String name, String secCik, String countryCode, String industryName,
                                     String website, String description) {}
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record NewOrganization(String name, String secCik, String countryCode, String industryName,
                                  String website, String description) {}
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record NewSecurity(String name, String kind, String isin, String assetCode, String ticker, String wkn,
                              Long organizationId, String countryCode, String sectorCode, String description,
                              String benchmark, String expenseRatioPct, String distribution, String replication) {}

    // Market Data returns the issuer embedded, but PUT expects just its ID and replaces all editable fields.
    @JsonIgnoreProperties(ignoreUnknown = true)
    record InstrumentDetails(String name, String kind, String isin, String assetCode, String ticker, String wkn,
                             RemoteOrganization organization, String countryCode, String sectorCode, String description,
                             String benchmark, String expenseRatioPct, String distribution, String replication) {
        NewSecurity editable() {
            return new NewSecurity(name, kind, isin, assetCode, ticker, wkn, organization == null ? null : organization.id(),
                    countryCode, sectorCode, description, benchmark, expenseRatioPct, distribution, replication);
        }
    }

    public record NewListing(long instrumentId, String symbol, String exchange, String currency) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RemoteFeed(String provider, String providerSymbol, String interval) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RemoteListing(long id, String symbol, String currency, String exchange, List<RemoteFeed> feeds) {}
    public record FeedInterval(String interval) {}
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record ProviderRequest(String dataset, String provider, String symbol, String isin, String from, String to) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RemoteJob(long id, ProviderRequest request, String status, String createdAt, long rowsWritten) {}

    @GET @Path("organizations")
    public List<RemoteOrganization> organizations() {
        authorize();
        return pages("organizations", RemoteOrganization[].class);
    }

    @GET @Path("instruments/{id}/listings")
    public List<RemoteListing> listings(@PathParam("id") long id) {
        authorize();
        return pages("instruments/" + positive(id) + "/listings", RemoteListing[].class);
    }

    private <T> List<T> pages(String resource, Class<T[]> type) {
        var items = new ArrayList<T>();
        while (true) {
            var page = client.fetch(resource + "?limit=1000&offset=" + items.size(), type);
            items.addAll(List.of(page));
            if (page.length < 1000) return items;
            if (items.size() >= 100000) throw ApiProblem.badGateway("Market-Data-Liste ist zu groß.");
        }
    }

    @GET @Path("jobs")
    public List<RemoteJob> jobs() {
        authorize();
        return List.of(client.fetch("sync-jobs?limit=10", RemoteJob[].class));
    }

    private long create(String resource, Object input) {
        authorize();
        if (input == null) throw ApiProblem.badRequest("Eingaben fehlen.");
        return client.write("POST", resource, input);
    }

    @POST @Path("jobs")
    public long start(ProviderRequest input) {
        return create("sync-jobs", input);
    }

    @POST @Path("organizations")
    public long organization(NewOrganization input) {
        return create("organizations", input);
    }

    @POST @Path("instruments")
    public long instrument(NewSecurity input) {
        return create("instruments", input);
    }

    @GET @Path("instruments/{id}")
    public NewSecurity instrument(@PathParam("id") long id) {
        authorize();
        return client.fetch("instruments/" + positive(id), InstrumentDetails.class).editable();
    }

    @PUT @Path("instruments/{id}")
    public void updateInstrument(@PathParam("id") long id, NewSecurity input) {
        authorize();
        if (input == null) throw ApiProblem.badRequest("Instrument fehlt.");
        client.write("PUT", "instruments/" + positive(id), input);
    }

    @PUT @Path("organizations/{id}")
    public void updateOrganization(@PathParam("id") long id, NewOrganization input) {
        authorize();
        if (input == null) throw ApiProblem.badRequest("Unternehmen fehlt.");
        client.write("PUT", "organizations/" + positive(id), input);
    }

    @POST @Path("listings")
    public long listing(NewListing input) {
        return create("listings", input);
    }

    @DELETE @Path("organizations/{id}")
    public void deleteOrganization(@PathParam("id") long id) {
        authorize();
        client.write("DELETE", "organizations/" + positive(id), null);
    }

    @DELETE @Path("instruments/{id}")
    public void deleteInstrument(@PathParam("id") long id, @QueryParam("includeFeeds") @DefaultValue("false") boolean includeFeeds) {
        authorize();
        client.write("DELETE", "instruments/" + positive(id) + (includeFeeds ? "/with-feeds" : ""), null);
    }

    @DELETE @Path("listings/{id}")
    public void deleteListing(@PathParam("id") long id) {
        authorize();
        client.write("DELETE", "listings/" + positive(id), null);
    }

    private static String feedPath(long id, String symbol) {
        if (symbol == null || !symbol.matches("[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}"))
            throw ApiProblem.badRequest("Ungültiges EODHD-Symbol.");
        return "listings/" + positive(id) + "/feeds/eodhd/" + symbol;
    }

    @PUT @Path("listings/{id}/feeds/{symbol}")
    public void feed(@PathParam("id") long id, @PathParam("symbol") String symbol, FeedInterval input) {
        authorize();
        if (input == null) throw ApiProblem.badRequest("Abrufintervall fehlt.");
        client.write("PUT", feedPath(id, symbol), input);
    }

    @DELETE @Path("listings/{id}/feeds/{symbol}")
    public void deleteFeed(@PathParam("id") long id, @PathParam("symbol") String symbol) {
        authorize();
        client.write("DELETE", feedPath(id, symbol), null);
    }
}
