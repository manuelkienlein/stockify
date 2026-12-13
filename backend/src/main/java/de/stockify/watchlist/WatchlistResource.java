package de.stockify.watchlist;

import de.stockify.auth.TokenAccess;
import de.stockify.marketdata.MarketValidation;
import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;

@TokenAccess(TokenAccess.Area.PORTFOLIO)
@Path("/api/v1/portfolios/{portfolioId}/watchlist")
@Produces(MediaType.APPLICATION_JSON)
public class WatchlistResource {
    private final WatchlistRepository market;

    @Inject
    public WatchlistResource(WatchlistRepository market) {
        this.market = market;
    }

    @GET
    public List<String> watchlist(@PathParam("portfolioId") String portfolioId) {
        return market.watchlist(MarketValidation.portfolioId(portfolioId));
    }

    @PUT
    @Path("/{instrumentId}")
    public void add(@PathParam("portfolioId") String portfolioId, @PathParam("instrumentId") String instrumentId) {
        market.addToWatchlist(MarketValidation.portfolioId(portfolioId), MarketValidation.instrumentId(instrumentId));
    }

    @DELETE
    @Path("/{instrumentId}")
    public void remove(@PathParam("portfolioId") String portfolioId, @PathParam("instrumentId") String instrumentId) {
        market.removeFromWatchlist(MarketValidation.portfolioId(portfolioId), MarketValidation.instrumentId(instrumentId));
    }
}
