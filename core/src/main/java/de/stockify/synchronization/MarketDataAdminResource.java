package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

@TokenAccess
@Path("/api/v1/admin/market-data")
@Produces(MediaType.APPLICATION_JSON)
public class MarketDataAdminResource {
    private final AccountContext account;
    private final MarketDataBatch batches;
    private final SyncJobs jobs;
    private final MarketDataPull pull;
    private final MarketDataClient client;

    @Inject
    public MarketDataAdminResource(AccountContext account, MarketDataBatch batches, SyncJobs jobs, MarketDataPull pull,
                                   MarketDataClient client) {
        this.client = client;
        this.pull = pull;
        this.jobs = jobs;
        this.account = account;
        this.batches = batches;
    }

    @GET
    public MarketDataBatch.Overview overview() {
        account.requireAdmin();
        return batches.overview();
    }

    @PUT @Path("/eodhd-schedule")
    @Consumes(MediaType.APPLICATION_JSON)
    public void scheduleEodhd(MarketDataBatch.EodhdSchedule request) {
        account.requireAdmin();
        batches.scheduleEodhd(request);
    }

    @GET @Path("/status")
    public MarketDataStatus status() {
        account.requireAdmin();
        if (!client.enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        try {
            return client.status();
        } catch (ProviderError error) {
            throw ApiProblem.badGateway(error.getMessage());
        }
    }

    @GET @Path("/pull")
    public MarketDataPull.PullStatus pullStatus() {
        account.requireAdmin();
        if (!pull.enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        return pull.status();
    }

    @POST @Path("/pull")
    public RestResponse<MarketDataPull.PullStatus> pull(@QueryParam("full") @DefaultValue("false") boolean full) {
        account.requireAdmin();
        return RestResponse.ResponseBuilder.accepted(pull.start(full)).build();
    }

    @GET @Path("/runs")
    public List<SyncJobs.Summary> recent(@QueryParam("limit") @DefaultValue("10") int limit) {
        account.requireAdmin();
        return jobs.recent(limit);
    }

    @GET @Path("/runs/{runId}")
    public MarketDataBatch.Run run(@PathParam("runId") UUID id) {
        account.requireAdmin();
        return jobs.get(id);
    }

    @POST @Path("/runs")
    @Consumes(MediaType.APPLICATION_JSON)
    public RestResponse<MarketDataBatch.Run> createRun(MarketDataBatch.Request request, @Context UriInfo uri) {
        account.requireAdmin();
        var run = batches.start(request);
        var location = uri.getAbsolutePathBuilder().path(run.id().toString()).build();
        return RestResponse.ResponseBuilder.accepted(run).location(location).build();
    }
}
