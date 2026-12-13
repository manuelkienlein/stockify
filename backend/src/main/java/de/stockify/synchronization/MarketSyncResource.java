package de.stockify.synchronization;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import org.jboss.resteasy.reactive.RestResponse;

@de.stockify.auth.SyncAuthentication
@Path("/api/v1/instruments/{instrumentId}/market-sync")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class MarketSyncResource {
    private final MarketSync sync;

    @Inject
    public MarketSyncResource(MarketSync sync) {
        this.sync = sync;
    }

    @GET
    public MarketSync.Status status(@PathParam("instrumentId") String instrumentId,
                           @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization) {
        requireSyncKey(authorization);
        return sync.status(MarketValidation.instrumentId(instrumentId));
    }

    @POST
    public RestResponse<MarketSync.Run> run(@PathParam("instrumentId") String instrumentId,
                        @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization,
                        MarketSync.Request request) {
        requireSyncKey(authorization);
        var result = sync.run(MarketValidation.instrumentId(instrumentId),
                request == null ? new MarketSync.Request(null, null, false) : request);
        int status = result.state() != MarketSync.State.FAILED ? 200 : switch (result.failure().code()) {
            case "RATE_LIMITED", "MINUTE_LIMIT" -> 429;
            case "STORAGE_ERROR" -> 500;
            default -> 502;
        };
        return RestResponse.ResponseBuilder.ok(result).status(status).build();
    }

    private void requireSyncKey(String authorization) {
        if (!sync.manualEnabled()) {
            throw ApiProblem.unavailable("Manual market sync is not configured.");
        }
        if (!sync.authorized(authorization)) {
            throw ApiProblem.unauthorized("A valid market sync bearer key is required.");
        }
    }
}
