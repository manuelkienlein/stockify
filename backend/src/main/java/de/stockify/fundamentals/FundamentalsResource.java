package de.stockify.fundamentals;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.marketdata.MarketModels;
import de.stockify.marketdata.MarketValidation;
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
import jakarta.ws.rs.core.MediaType;
import java.time.LocalDate;

import static de.stockify.marketdata.MarketModels.Fundamentals;
import static de.stockify.marketdata.MarketModels.FundamentalsBatchInput;
import static de.stockify.marketdata.MarketModels.FundamentalsBatchResult;
import static de.stockify.marketdata.MarketModels.Page;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/instruments/{instrumentId}/fundamentals")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class FundamentalsResource {
    private final FundamentalsStore fundamentals;
    private final AccountContext account;

    @Inject
    public FundamentalsResource(FundamentalsStore fundamentals, AccountContext account) {
        this.account = account;
        this.fundamentals = fundamentals;
    }

    @GET
    public Page<Fundamentals> list(
            @PathParam("instrumentId") String instrumentId,
            @QueryParam("from") String from,
            @QueryParam("to") String to,
            @QueryParam("source") String source,
            @QueryParam("currency") String currency,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("100") int limit
    ) {
        MarketValidation.page(offset, limit);
        LocalDate start = MarketValidation.queryDate(from, "From");
        LocalDate end = MarketValidation.queryDate(to, "To");
        if (start != null && end != null && start.isAfter(end)) {
            throw ApiProblem.badRequest("From cannot be after to.");
        }
        return fundamentals.list(MarketValidation.instrumentId(instrumentId), start, end,
                source == null ? null : MarketValidation.source(source),
                currency == null ? null : MarketValidation.currency(currency), offset, limit);
    }

    @POST
    public FundamentalsBatchResult upsert(@PathParam("instrumentId") String instrumentId, FundamentalsBatchInput input) {
        account.requireAdmin();
        return fundamentals.save(MarketValidation.instrumentId(instrumentId), input, account.ownerId());
    }

    @GET
    @Path("/history")
    public java.util.List<FundamentalsStore.Revision> history(@PathParam("instrumentId") String id,
            @QueryParam("year") int year, @QueryParam("period") MarketModels.FiscalPeriod period,
            @QueryParam("currency") String currency, @QueryParam("source") String source) {
        account.requireAdmin();
        return fundamentals.history(MarketValidation.instrumentId(id),year,period,
                MarketValidation.currency(currency),MarketValidation.source(source));
    }
}
