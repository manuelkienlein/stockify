package de.stockify.ledger;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.ledger.LedgerModels.*;

@TokenAccess
@Path("/api/v1/portfolios")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class LedgerResource {
    private final LedgerService service;
    private final AccountContext account;
    private final PendingImports pending;
    private final TransactionImportService imports;

    @Inject
    public LedgerResource(LedgerService service, AccountContext account, PendingImports pending, TransactionImportService imports) {
        this.account = account;
        this.pending = pending;
        this.imports = imports;
        this.service = service;
    }

    @GET
    public List<Portfolio> portfolios() {
        return service.portfolios(account.ownerId());
    }

    @POST
    public RestResponse<Portfolio> createPortfolio(PortfolioInput input, @Context UriInfo uriInfo) {
        Portfolio portfolio = service.createPortfolio(account.ownerId(), input);
        var location = uriInfo.getAbsolutePathBuilder().path(portfolio.id()).build();
        return RestResponse.ResponseBuilder.<Portfolio>created(location).entity(portfolio).build();
    }

    @GET
    @Path("/{portfolioId}")
    public Portfolio portfolio(@PathParam("portfolioId") String portfolioId) {
        return service.portfolio(portfolioId);
    }

    @PUT
    @Path("/{portfolioId}")
    public Portfolio renamePortfolio(@PathParam("portfolioId") String portfolioId, PortfolioName input) {
        return service.renamePortfolio(account.ownerId(), portfolioId, input);
    }

    @DELETE
    @Path("/{portfolioId}")
    public void deletePortfolio(@PathParam("portfolioId") String portfolioId) {
        service.deletePortfolio(account.ownerId(), portfolioId);
    }

    @GET
    @Path("/{portfolioId}/transactions/overview")
    public LedgerOverview overview(@PathParam("portfolioId") String portfolioId) {
        return service.overview(portfolioId);
    }

    @GET
    @Path("/{portfolioId}/transactions")
    public EntryPage entries(@PathParam("portfolioId") String portfolioId,
                            @QueryParam("from") String from, @QueryParam("to") String to,
                            @QueryParam("type") String type, @QueryParam("instrumentId") String instrumentId,
                            @QueryParam("q") String query,
                            @QueryParam("newestFirst") @DefaultValue("false") boolean newestFirst,
                            @QueryParam("limit") @DefaultValue("200") int limit,
                            @QueryParam("offset") @DefaultValue("0") int offset) {
        return service.entries(portfolioId, LedgerValidation.queryDate(from), LedgerValidation.queryDate(to),
            bookingType(type), instrumentId, query, newestFirst, limit, offset);
    }

    @POST
    @Path("/{portfolioId}/transactions")
    public RestResponse<Entry> createEntry(@PathParam("portfolioId") String portfolioId, EntryInput input, @Context UriInfo uriInfo) {
        return createdEntry(service.createEntry(portfolioId, input), uriInfo);
    }

    @POST @Path("/{portfolioId}/foreign-transactions")
    public RestResponse<Entry> createForeign(@PathParam("portfolioId") String portfolioId, ForeignBooking input,
                                             @Context UriInfo uri) {
        return createdEntry(service.createForeign(portfolioId, input), uri);
    }

    private static RestResponse<Entry> createdEntry(Entry entry, UriInfo uri) {
        var location = uri.getBaseUriBuilder().path(LedgerResource.class).path("{portfolioId}/transactions/{id}")
                .build(entry.portfolioId(), entry.id());
        return RestResponse.ResponseBuilder.<Entry>created(location).entity(entry).build();
    }

    @GET @Path("/{portfolioId}/corporate-actions")
    public List<Split> splits(@PathParam("portfolioId") String portfolioId) {
        return service.splits(portfolioId);
    }

    @PUT @Path("/{portfolioId}/corporate-actions/{actionId}/booking")
    public Entry apply(@PathParam("portfolioId") String portfolioId, @PathParam("actionId") UUID actionId, ApplySplit request) {
        return service.applySplit(portfolioId,actionId,request);
    }

    @GET
    @Path("/{portfolioId}/transactions/{transactionId}")
    public Entry entry(@PathParam("portfolioId") String portfolioId, @PathParam("transactionId") String transactionId) {
        return service.entry(portfolioId, transactionId(transactionId));
    }

    public record VoidRequest(String reason) {}

    @POST @Path("/{portfolioId}/transactions/{transactionId}/cancellations")
    public void voidEntry(@PathParam("portfolioId") String portfolioId, @PathParam("transactionId") String transactionId,
                              VoidRequest input) {
        service.voidEntry(portfolioId, transactionId(transactionId), account.ownerId(), input == null ? null : input.reason());
    }

    @GET
    @Path("/{portfolioId}/imports")
    public List<ImportBatch> imports(@PathParam("portfolioId") String portfolioId,
                                    @QueryParam("limit") @DefaultValue("50") int limit,
                                    @QueryParam("offset") @DefaultValue("0") int offset) {
        return imports.imports(portfolioId, limit, offset);
    }

    public record Upload(UUID id) {}

    @GET @Path("/{portfolioId}/imports/{id}")
    public ImportBatch batch(@PathParam("portfolioId") String portfolio, @PathParam("id") UUID id) {
        return imports.batch(portfolio, id);
    }

    @POST @Path("/{portfolioId}/uploads")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public RestResponse<Upload> createUpload(@PathParam("portfolioId") String portfolio, @QueryParam("filename") String filename,
                                             java.io.InputStream file, @Context UriInfo uri) throws java.io.IOException {
        Upload result = archive(portfolio, filename, file);
        var location = uri.getBaseUriBuilder().path(LedgerResource.class).path("{portfolioId}/imports/{id}")
                .build(portfolio, result.id());
        return RestResponse.ResponseBuilder.<Upload>created(location).entity(result).build();
    }

    private Upload archive(String portfolio, String filename, java.io.InputStream file) throws java.io.IOException {
        if (file == null) throw ApiProblem.badRequest("Datei fehlt.");
        int limit = 10 * 1024 * 1024;
        byte[] bytes = file.readNBytes(limit + 1);
        if (bytes.length > limit) throw ApiProblem.badRequest("Die Datei darf maximal 10 MiB groß sein.");
        return new Upload(imports.archiveUpload(portfolio,filename,bytes));
    }

    @POST @Path("/{portfolioId}/import-previews")
    public ImportResult preview(@PathParam("portfolioId") String portfolioId, ImportInput input) {
        return imports.preview(portfolioId, input);
    }

    @POST
    @Path("/{portfolioId}/imports")
    public ImportResult commit(@PathParam("portfolioId") String portfolioId, ImportInput input) {
        return imports.commit(portfolioId, input);
    }

    @GET @Path("/{portfolioId}/pending-imports")
    public List<PendingImports.PendingSummary> pending(@PathParam("portfolioId") String portfolio,
                                                       @QueryParam("isin") String isin) {
        return pending.list(portfolio, LedgerValidation.isin(isin));
    }

    @POST @Path("/{portfolioId}/imports/{id}/attempts")
    public ImportResult resume(@PathParam("portfolioId") String portfolio, @PathParam("id") UUID id,
                               @QueryParam("allowPartial") @DefaultValue("false") boolean allowPartial) {
        return imports.resume(portfolio, id, allowPartial);
    }

    private static BookingType bookingType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return BookingType.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw ApiProblem.badRequest("Unknown transaction type.");
        }
    }

    private static UUID transactionId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw ApiProblem.badRequest("Transaction ID must be a UUID.");
        }
    }
}
