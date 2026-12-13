package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.marketdata.MarketValidation;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import static de.stockify.marketdata.MarketModels.FundamentalsBatchResult;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/instruments/{instrumentId}/fundamentals")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class ReportImportResource {
    private final FundamentalsImport imports;
    private final AccountContext account;

    @Inject
    public ReportImportResource(FundamentalsImport imports, AccountContext account) {
        this.imports = imports;
        this.account = account;
    }

    @POST @Path("/import-previews")
    public FundamentalsImport.ImportPreview preview(@PathParam("instrumentId") String id, FundamentalsImport.ImportRequest input) {
        account.requireAdmin();
        return imports.preview(MarketValidation.instrumentId(id), input);
    }

    @POST @Path("/imports")
    public FundamentalsBatchResult importReports(@PathParam("instrumentId") String id, FundamentalsImport.ImportSelection input) {
        account.requireAdmin();
        return imports.save(MarketValidation.instrumentId(id), input);
    }
}
