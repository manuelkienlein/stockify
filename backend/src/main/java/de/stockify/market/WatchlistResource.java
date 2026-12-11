package de.stockify.market;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

@Path("/api/v1/portfolios/{portfolioId}/watchlist")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Watchlists")
public class WatchlistResource {
    private final MarketStore market;

    @Inject
    public WatchlistResource(MarketStore market) {
        this.market = market;
    }

    @GET
    @Operation(summary = "List the IDs of instruments on a portfolio watchlist")
    public List<String> watchlist(@PathParam("portfolioId") String portfolioId) {
        return market.watchlist(MarketValidation.portfolioId(portfolioId));
    }

    @PUT
    @Path("/{instrumentId}")
    @Operation(summary = "Add an instrument to a watchlist")
    public void add(@PathParam("portfolioId") String portfolioId, @PathParam("instrumentId") String instrumentId) {
        market.addToWatchlist(MarketValidation.portfolioId(portfolioId), MarketValidation.instrumentId(instrumentId));
    }

    @DELETE
    @Path("/{instrumentId}")
    @Operation(summary = "Remove an instrument from a watchlist")
    public void remove(@PathParam("portfolioId") String portfolioId, @PathParam("instrumentId") String instrumentId) {
        market.removeFromWatchlist(MarketValidation.portfolioId(portfolioId), MarketValidation.instrumentId(instrumentId));
    }
}
