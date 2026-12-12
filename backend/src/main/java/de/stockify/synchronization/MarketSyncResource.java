package de.stockify.synchronization;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblemMapper.ProblemDetail;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityScheme;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@de.stockify.auth.SyncAuthentication
@Path("/api/v1/instruments/{instrumentId}/market-sync")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Market data sync")
@SecurityScheme(securitySchemeName = "marketSyncBearer", type = SecuritySchemeType.HTTP, scheme = "bearer")
@SecurityRequirement(name = "marketSyncBearer")
public class MarketSyncResource {
    private final MarketSync sync;

    @Inject
    public MarketSyncResource(MarketSync sync) {
        this.sync = sync;
    }

    @GET
    @Operation(summary = "Get the configured EODHD mapping and latest sync status for this process")
    @APIResponse(responseCode = "200", description = "Configured mapping and the last observed run",
            content = @Content(schema = @Schema(implementation = MarketSync.Status.class)))
    public Response status(@PathParam("instrumentId") String instrumentId,
                           @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization, @Context UriInfo uri) {
        requireSyncKey(authorization, uri);
        return Response.ok(sync.status(MarketValidation.instrumentId(instrumentId)))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    @POST
    @Operation(summary = "Fetch and store daily EODHD prices and optional annual company fundamentals")
    @APIResponse(responseCode = "200", description = "Sync completed; the state indicates success, no data or partial success",
            content = @Content(schema = @Schema(implementation = MarketSync.Run.class)))
    @APIResponse(responseCode = "502", description = "The market data provider request failed",
            content = @Content(schema = @Schema(implementation = MarketSync.Run.class)))
    @APIResponse(responseCode = "429", description = "The market data quota has been reached",
            content = @Content(schema = @Schema(implementation = MarketSync.Run.class)))
    public Response run(@PathParam("instrumentId") String instrumentId,
                        @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization, @Context UriInfo uri,
                        MarketSync.Request request) {
        requireSyncKey(authorization, uri);
        var result = sync.run(MarketValidation.instrumentId(instrumentId),
                request == null ? new MarketSync.Request(null, null, false) : request);
        int status = result.state() != MarketSync.State.FAILED ? 200 : switch (result.failure().code()) {
            case "RATE_LIMITED", "MINUTE_LIMIT" -> 429;
            case "STORAGE_ERROR" -> 500;
            default -> 502;
        };
        return Response.status(status).entity(result).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private void requireSyncKey(String authorization, UriInfo uri) {
        if (!sync.manualEnabled()) {
            throw authError(503, "Service Unavailable", "Manual market sync is not configured.", uri);
        }
        if (!sync.authorized(authorization)) {
            throw authError(401, "Unauthorized", "A valid market sync bearer key is required.", uri);
        }
    }

    private static WebApplicationException authError(int status, String title, String detail, UriInfo uri) {
        var body = new ProblemDetail("about:blank", title, status, detail, uri.getRequestUri().getRawPath());
        var response = Response.status(status).type("application/problem+json").entity(body)
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (status == 401) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return new WebApplicationException(response.build());
    }
}
