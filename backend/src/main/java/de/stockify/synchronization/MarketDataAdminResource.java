package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

@TokenAccess(TokenAccess.Area.CATALOG)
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

    @GET @Path("/runs/{runId}")
    public MarketDataBatch.Run run(@PathParam("runId") UUID id) {
        account.requireAdmin();
        var run = batches.latest();
        if (run == null || !run.id().equals(id)) throw ApiProblem.notFound("Market data run not found.");
        return run;
    }

    @POST @Path("/runs")
    public RestResponse<MarketDataBatch.Run> createRun(MarketDataBatch.Request request, @Context UriInfo uri) {
        account.requireAdmin();
        var run = batches.start(request);
        var location = uri.getAbsolutePathBuilder().path(run.id().toString()).build();
        return RestResponse.ResponseBuilder.accepted(run).location(location).build();
    }
}
