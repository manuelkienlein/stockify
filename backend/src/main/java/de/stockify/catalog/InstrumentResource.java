package de.stockify.catalog;

import de.stockify.auth.AccountContext;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.PriceRepository;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.time.LocalDate;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import static de.stockify.marketdata.MarketModels.Instrument;
import static de.stockify.marketdata.MarketModels.InstrumentInput;
import static de.stockify.marketdata.MarketModels.Page;
import static de.stockify.marketdata.MarketModels.Price;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;
import static de.stockify.marketdata.MarketModels.PriceBatchResult;

@Path("/api/v1/instruments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Instruments and prices")
public class InstrumentResource {
    private final InstrumentRepository market;
    private final AccountContext account;
    private final PriceRepository prices;

    @Inject
    public InstrumentResource(InstrumentRepository market, AccountContext account, PriceRepository prices) {
        this.account = account;
        this.prices = prices;
        this.market = market;
    }

    @GET
    @Operation(summary = "Search the instrument catalogue by name, symbol, ISIN or ID")
    public Page<Instrument> instruments(
            @QueryParam("q") String query,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("100") int limit
    ) {
        MarketValidation.page(offset, limit);
        return market.instruments(MarketValidation.query(query), offset, limit);
    }

    @POST
    @Path("/lookup")
    @Operation(summary = "Read a bounded set of instruments by exact ID")
    public List<Instrument> lookup(List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 500) {
            throw ApiProblem.badRequest("Provide between 1 and 500 instrument IDs.");
        }
        return market.lookup(ids.stream().map(MarketValidation::instrumentId).distinct().toList());
    }

    @POST
    @Operation(summary = "Create an instrument")
    @APIResponse(responseCode = "201", description = "Instrument created",
            content = @Content(schema = @Schema(implementation = Instrument.class)))
    public Response createInstrument(InstrumentInput input, @Context UriInfo uriInfo) {
        account.requireAdmin();
        Instrument instrument = market.createInstrument(MarketValidation.instrument(input));
        return Response.created(uriInfo.getAbsolutePathBuilder().path(instrument.id()).build()).entity(instrument).build();
    }

    @GET
    @Path("/{instrumentId}")
    @Operation(summary = "Get an instrument")
    public Instrument instrument(@PathParam("instrumentId") String instrumentId) {
        return market.instrument(MarketValidation.instrumentId(instrumentId));
    }

    @GET
    @Path("/{instrumentId}/prices")
    @Operation(summary = "List observed price data; dates are inclusive and ordered ascending")
    public Page<Price> prices(
            @PathParam("instrumentId") String instrumentId,
            @QueryParam("from") String from,
            @QueryParam("to") String to,
            @QueryParam("source") String source,
            @QueryParam("currency") String currency,
            @QueryParam("preferred") @DefaultValue("false") boolean preferred,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("100") int limit
    ) {
        MarketValidation.page(offset, limit);
        LocalDate start = MarketValidation.queryDate(from, "From");
        LocalDate end = MarketValidation.queryDate(to, "To");
        if (start != null && end != null && start.isAfter(end)) {
            throw ApiProblem.badRequest("From cannot be after to.");
        }
        return prices.prices(
                MarketValidation.instrumentId(instrumentId), start, end,
                source == null ? null : MarketValidation.source(source),
                currency == null ? null : MarketValidation.currency(currency), offset, limit, preferred
        );
    }

    @POST
    @Path("/{instrumentId}/prices")
    @Operation(summary = "Create or update a batch of daily prices for a single source and currency",
            description = "MANUAL prices may include recordedAt as an ISO-8601 offset timestamp on the quote date. "
                    + "A new value replaces an existing price from the same source, date and currency.")
    public PriceBatchResult upsertPrices(@PathParam("instrumentId") String instrumentId, PriceBatchInput input) {
        String id = MarketValidation.instrumentId(instrumentId);
        PriceBatchInput batch = MarketValidation.priceBatch(input);
        account.requireAdmin();
        return prices.upsertPrices(id, batch);
    }
}
