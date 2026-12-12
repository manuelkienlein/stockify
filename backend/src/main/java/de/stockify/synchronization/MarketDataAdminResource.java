package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("/api/v1/admin/market-data")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class MarketDataAdminResource {
    private final AccountContext account;
    private final MarketDataBatch batches;

    @Inject
    public MarketDataAdminResource(AccountContext account, MarketDataBatch batches) {
        this.account = account;
        this.batches = batches;
    }

    @GET
    public MarketDataBatch.Overview overview() {
        account.requireAdmin();
        return batches.overview();
    }

    @GET
    @Path("/run")
    public MarketDataBatch.Run latest() {
        account.requireAdmin();
        return batches.latest();
    }

    @POST
    @Path("/run")
    public MarketDataBatch.Run start(MarketDataBatch.Request request) {
        account.requireAdmin();
        return batches.start(request);
    }
}
