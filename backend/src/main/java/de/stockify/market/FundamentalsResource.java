package de.stockify.market;

import de.stockify.auth.AccountContext;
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
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.time.LocalDate;

import static de.stockify.market.MarketModels.Fundamentals;
import static de.stockify.market.MarketModels.FundamentalsBatchInput;
import static de.stockify.market.MarketModels.FundamentalsBatchResult;
import static de.stockify.market.MarketModels.Page;

@Path("/api/v1/instruments/{instrumentId}/fundamentals")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Fundamentals")
public class FundamentalsResource {
    private final FundamentalsStore fundamentals;
    @Inject FundamentalsImport imports;
    @Inject AccountContext account;

    @Inject
    public FundamentalsResource(FundamentalsStore fundamentals) {
        this.fundamentals = fundamentals;
    }

    @GET
    @Operation(summary = "List reported fundamentals by inclusive fiscal period end")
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
    @Operation(summary = "Create or replace reported fundamentals for fiscal years or quarters",
            description = "The source and reporting currency identify an observation. Financial amounts are reported in currency units, EPS in currency units per share, and P/E as a unitless multiple. Empty components are preserved.")
    public FundamentalsBatchResult upsert(@PathParam("instrumentId") String instrumentId, FundamentalsBatchInput input) {
        account.requireAdmin();
        return fundamentals.save(MarketValidation.instrumentId(instrumentId), input, account.ownerId());
    }

    @PUT
    @Operation(summary = "Save the selected component or the non-empty components of a report")
    public FundamentalsBatchResult replace(@PathParam("instrumentId") String instrumentId, FundamentalsBatchInput input) {
        account.requireAdmin();
        return fundamentals.save(MarketValidation.instrumentId(instrumentId), input, account.ownerId());
    }

    @GET
    @Path("/history")
    @Operation(summary = "List immutable original and correction revisions for a report")
    public java.util.List<FundamentalsStore.Revision> history(@PathParam("instrumentId") String id,
            @QueryParam("year") int year, @QueryParam("period") MarketModels.FiscalPeriod period,
            @QueryParam("currency") String currency, @QueryParam("source") String source) {
        account.requireAdmin();
        return fundamentals.history(MarketValidation.instrumentId(id),year,period,
                MarketValidation.currency(currency),MarketValidation.source(source));
    }

    @POST
    @Path("/import-preview")
    @Operation(summary = "Preview annual and quarterly reports from a financial data provider")
    public FundamentalsImport.ImportPreview preview(@PathParam("instrumentId") String id, FundamentalsImport.ImportRequest input) {
        account.requireAdmin();
        return imports.preview(MarketValidation.instrumentId(id), input);
    }

    @POST
    @Path("/import")
    @Operation(summary = "Save the selected reports from a provider preview")
    public FundamentalsBatchResult importReports(@PathParam("instrumentId") String id, FundamentalsImport.ImportSelection input) {
        account.requireAdmin();
        return imports.save(MarketValidation.instrumentId(id), input);
    }
}
