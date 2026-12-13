package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/catalog")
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

    @POST @Path("instruments/{id}/sync-runs")
    public MarketSync.Run sync(@PathParam("id") String id) {
        account.requireAdmin();
        return sync.runConfigured(id);
    }
}
