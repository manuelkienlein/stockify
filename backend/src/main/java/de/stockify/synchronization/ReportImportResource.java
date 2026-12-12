package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.marketdata.MarketValidation;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import static de.stockify.marketdata.MarketModels.Fundamentals;
import static de.stockify.marketdata.MarketModels.FundamentalsBatchResult;

@Path("/api/v1/instruments/{instrumentId}/fundamentals")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Fundamentals")
public class ReportImportResource {
    private final FundamentalsImport imports;
    private final AccountContext account;

    @Inject
    public ReportImportResource(FundamentalsImport imports, AccountContext account) {
        this.imports = imports;
        this.account = account;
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
