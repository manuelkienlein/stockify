package de.stockify.synchronization;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblem;
import de.stockify.catalog.InstrumentMappingService;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/api/v1/admin/market-data/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@TokenAccess
public class MarketDataCatalogResource {
    private final InstrumentMappingService mappings;
    private final AccountContext account;
    private final MarketDataPull pull;
    private final MarketDataClient client;

    @Inject
    MarketDataCatalogResource(InstrumentMappingService mappings, AccountContext account, MarketDataPull pull, MarketDataClient client) {
        this.mappings = mappings;
        this.account = account;
        this.pull = pull;
        this.client = client;
    }

    public record RemoteQuote(String close, LocalDate date, String currency, String exchange, String source, Instant updatedAt) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RemoteInstrument(long id, String key, String name, String kind, String symbol, String currency,
                                   String wkn, Long organizationId, String exchange, Integer activeFeeds,
                                   Instant lastPriceSync, RemoteQuote latestQuote) {}
    public record RemotePair(String pair, String date, String rate, String source) {}
    public record RemoteCurrency(String code, String name, boolean fxEnabled) {}
    public record RemoteCatalog(List<RemoteInstrument> instruments, List<RemotePair> pairs, List<RemoteCurrency> currencies) {}
    public record CatalogSelection(RemoteCatalog catalog, MarketDataSelection subscription, List<String> pending,
                                   List<String> local, boolean management) {}

    private void requireConnection() {
        account.requireAdmin();
        if (!client.enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
    }

    @GET
    public CatalogSelection catalog() {
        requireConnection();
        var catalog = client.fetch("sync-catalog", RemoteCatalog.class);
        if (catalog.instruments() == null || catalog.pairs() == null || catalog.currencies() == null)
            throw ApiProblem.badGateway("Market Data hat einen unvollständigen Katalog geliefert.");
        return new CatalogSelection(catalog, pull.subscription(), mappings.pendingKeys(), mappings.localKeys(), client.canManage());
    }

    @PUT @Path("subscription")
    public void subscription(MarketDataSelection request) {
        requireConnection();
        pull.subscribe(request);
    }

    public record SubscriptionChange(MarketDataSelection previous, MarketDataSelection selection) {}

    @POST @Path("subscription")
    public MarketDataPull.PullStatus change(SubscriptionChange request) {
        requireConnection();
        if (request == null) throw ApiProblem.badRequest("Auswahl fehlt.");
        return pull.changeSubscription(request.previous(), request.selection());
    }

    @POST @Path("pull")
    public RestResponse<MarketDataPull.PullStatus> sync(MarketDataSelection request) {
        requireConnection();
        return RestResponse.ResponseBuilder.accepted(pull.start(request)).build();
    }
}
