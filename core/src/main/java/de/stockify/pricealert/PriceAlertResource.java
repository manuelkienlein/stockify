package de.stockify.pricealert;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.pricealert.PriceAlerts.*;

@TokenAccess
@Path("/api/v1/users/me/price-alerts")
@Produces(MediaType.APPLICATION_JSON)
public class PriceAlertResource {
    @Inject AccountContext account;
    @Inject PriceAlertService alerts;

    @GET
    public List<Alert> list() {
        return alerts.list(account.ownerId());
    }

    @GET @Path("quotes")
    public List<Quote> quotes(@QueryParam("instrumentId") String instrumentId) {
        return alerts.quotes(instrumentId);
    }

    @POST @Consumes(MediaType.APPLICATION_JSON)
    public RestResponse<Alert> create(Input input) {
        return RestResponse.status(RestResponse.Status.CREATED, alerts.save(account.ownerId(), null, input));
    }

    @PUT @Path("{alertId}") @Consumes(MediaType.APPLICATION_JSON)
    public Alert replace(@PathParam("alertId") UUID id, Input input) {
        return alerts.save(account.ownerId(), id, input);
    }

    @DELETE @Path("{alertId}")
    public void delete(@PathParam("alertId") UUID id) {
        alerts.delete(account.ownerId(), id);
    }
}
