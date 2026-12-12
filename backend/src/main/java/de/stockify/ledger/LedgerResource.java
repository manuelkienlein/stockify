package de.stockify.ledger;

import de.stockify.auth.AccountContext;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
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
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;
import java.util.UUID;

import static de.stockify.ledger.LedgerModels.*;

@Path("/api/v1/portfolios")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Portfolio ledger")
public class LedgerResource {
    private final LedgerService service;
    @Inject AccountContext account;
    @Inject PendingImports pending;

    @Inject
    public LedgerResource(LedgerService service) {
        this.service = service;
    }

    @GET
    @Operation(summary = "List portfolios")
    public List<Portfolio> portfolios() {
        return service.portfolios(account.ownerId());
    }

    @POST
    @Operation(summary = "Create a portfolio")
    public Response createPortfolio(PortfolioInput input, @Context UriInfo uriInfo) {
        Portfolio portfolio = service.createPortfolio(account.ownerId(), input);
        return Response.created(uriInfo.getAbsolutePathBuilder().path(portfolio.id()).build()).entity(portfolio).build();
    }

    @GET
    @Path("/{portfolioId}")
    @Operation(summary = "Get a portfolio")
    public Portfolio portfolio(@PathParam("portfolioId") String portfolioId) {
        return service.portfolio(portfolioId);
    }

    @GET
    @Path("/{portfolioId}/transactions")
    @Operation(summary = "List active transactions in booking order")
    public EntryPage entries(@PathParam("portfolioId") String portfolioId,
                            @QueryParam("from") String from, @QueryParam("to") String to,
                            @QueryParam("type") String type, @QueryParam("instrumentId") String instrumentId,
                            @QueryParam("limit") @DefaultValue("200") int limit,
                            @QueryParam("offset") @DefaultValue("0") int offset) {
        return service.entries(portfolioId, LedgerValidation.queryDate(from), LedgerValidation.queryDate(to),
            bookingType(type), instrumentId, limit, offset);
    }

    @POST
    @Path("/{portfolioId}/transactions")
    @Operation(summary = "Add a manual transaction")
    public Response createEntry(@PathParam("portfolioId") String portfolioId, EntryInput input, @Context UriInfo uriInfo) {
        Entry entry = service.createEntry(portfolioId, input);
        return Response.created(uriInfo.getAbsolutePathBuilder().path(entry.id().toString()).build()).entity(entry).build();
    }

    @POST @Path("/{portfolioId}/transactions/foreign")
    public Entry foreign(@PathParam("portfolioId") String portfolioId, ForeignBooking input) {
        return service.createForeign(portfolioId, input);
    }

    @GET @Path("/{portfolioId}/corporate-actions")
    public List<Split> splits(@PathParam("portfolioId") String portfolioId) {
        return service.splits(portfolioId);
    }

    @POST @Path("/{portfolioId}/corporate-actions/{actionId}/apply")
    public Entry apply(@PathParam("portfolioId") String portfolioId, @PathParam("actionId") UUID actionId, ApplySplit request) {
        return service.applySplit(portfolioId,actionId,request);
    }

    @GET
    @Path("/{portfolioId}/transactions/{transactionId}")
    @Operation(summary = "Get an active transaction")
    public Entry entry(@PathParam("portfolioId") String portfolioId, @PathParam("transactionId") String transactionId) {
        return service.entry(portfolioId, transactionId(transactionId));
    }

    @DELETE
    @Path("/{portfolioId}/transactions/{transactionId}")
    @Operation(summary = "Void a transaction while retaining its ledger record")
    public Response deleteEntry(@PathParam("portfolioId") String portfolioId, @PathParam("transactionId") String transactionId) {
        return voidEntry(portfolioId, transactionId, null);
    }

    public record VoidRequest(String reason) {}

    @POST
    @Path("/{portfolioId}/transactions/{transactionId}/void")
    @Operation(summary = "Void a transaction with an optional explanation")
    public Response voidEntry(@PathParam("portfolioId") String portfolioId, @PathParam("transactionId") String transactionId,
                              VoidRequest input) {
        service.deleteEntry(portfolioId, transactionId(transactionId), account.ownerId(), input == null ? null : input.reason());
        return Response.noContent().build();
    }

    @GET
    @Path("/{portfolioId}/imports")
    @Operation(summary = "List portfolio uploads and import outcomes")
    public List<ImportBatch> imports(@PathParam("portfolioId") String portfolioId,
                                    @QueryParam("limit") @DefaultValue("50") int limit,
                                    @QueryParam("offset") @DefaultValue("0") int offset) {
        return service.imports(portfolioId, limit, offset);
    }

    public record Upload(UUID id) {}

    @POST @Path("/{portfolioId}/imports/upload")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public Upload upload(@PathParam("portfolioId") String portfolio, @QueryParam("filename") String filename,
                         java.io.InputStream file) throws java.io.IOException {
        int limit = 10 * 1024 * 1024;
        byte[] bytes = file.readNBytes(limit + 1);
        if (bytes.length > limit) throw ApiProblem.badRequest("Die Datei darf maximal 10 MiB groß sein.");
        return new Upload(service.archiveUpload(portfolio,filename,bytes));
    }

    @POST
    @Path("/{portfolioId}/imports/preview")
    @Operation(summary = "Preview a batch of normalized bookings without changing the ledger")
    public ImportResult preview(@PathParam("portfolioId") String portfolioId, ImportInput input) {
        return service.preview(portfolioId, input);
    }

    @POST
    @Path("/{portfolioId}/imports")
    @Operation(summary = "Atomically import normalized bookings and record the batch")
    public ImportResult commit(@PathParam("portfolioId") String portfolioId, ImportInput input) {
        return service.commit(portfolioId, input);
    }

    @GET @Path("/{portfolioId}/pending-imports")
    public List<PendingImports.Summary> pending(@PathParam("portfolioId") String portfolio) {
        return pending.list(portfolio);
    }

    @POST @Path("/{portfolioId}/pending-imports/{id}/resume")
    public ImportResult resume(@PathParam("portfolioId") String portfolio, @PathParam("id") UUID id) {
        return service.resume(portfolio,id);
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
