package de.stockify.marketdata;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.UUID;

import static de.stockify.marketdata.MarketEventsService.*;

@TokenAccess
@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class MarketEventsResource {
    private final MarketEventsService events;
    private final AccountContext account;

    @Inject
    public MarketEventsResource(MarketEventsService events, AccountContext account) {
        this.events = events;
        this.account = account;
    }

    @GET @Path("corporate-actions")
    public List<Action> actions(@QueryParam("instrumentId") String instrumentId) {
        return events.actions(instrumentId);
    }

    @POST @Path("corporate-actions")
    public Changes register(ActionInput action) {
        account.requireAdmin();
        return events.register(action, account.ownerId());
    }

    @DELETE @Path("corporate-actions/{id}")
    public void remove(@PathParam("id") UUID id) {
        account.requireAdmin();
        events.remove(id);
    }

    @GET @Path("fx-rates")
    public List<Rate> rates(@QueryParam("baseCurrency") String code, @QueryParam("quoteCurrency") String quote, @QueryParam("to") String through) {
        return events.rates(code, quote, through);
    }

    @POST @Path("fx-rates")
    public Changes rates(RatesInput input) {
        account.requireAdmin();
        return events.rates(input, account.ownerId());
    }
}
