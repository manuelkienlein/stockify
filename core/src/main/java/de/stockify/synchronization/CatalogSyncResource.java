package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

@TokenAccess
@Path("/api/v1/catalog/instruments/{id}/sync-runs")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CatalogSyncResource {
    private final MarketSync sync;
    private final AccountContext account;

    @Inject
    public CatalogSyncResource(MarketSync sync, AccountContext account) {
        this.sync = sync;
        this.account = account;
    }

    @GET
    public MarketSync.Status status(@PathParam("id") String id) {
        account.requireAdmin();
        return sync.status(MarketValidation.instrumentId(id));
    }

    @POST
    public MarketSync.Run sync(@PathParam("id") String id, MarketSync.Request request) {
        account.requireAdmin();
        var run = sync.runConfigured(MarketValidation.instrumentId(id), request);
        if (run.state() == MarketSync.State.FAILED) {
            var failure = run.failure();
            throw switch (failure.code()) {
                case "RATE_LIMITED", "MINUTE_LIMIT" -> ApiProblem.tooManyRequests(failure.message());
                case "STORAGE_ERROR" -> ApiProblem.unavailable(failure.message());
                default -> ApiProblem.badGateway(failure.message());
            };
        }
        return run;
    }
}
