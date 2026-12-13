package de.stockify.exchange;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.AdminFileUpload;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/catalog/exchange")
public class CatalogExchangeResource {
    private final AccountContext account;
    private final CatalogExchange exchange;

    @Inject
    public CatalogExchangeResource(AccountContext account, CatalogExchange exchange) {
        this.account = account;
        this.exchange = exchange;
    }

    public record Selection(List<String> ids, List<CatalogExchangeData> parts, Boolean includeDependencies) {
        Set<CatalogExchangeData> contents() {
            if (ids == null) throw ApiProblem.badRequest("Instrumentenauswahl fehlt.");
            if (parts == null) return EnumSet.allOf(CatalogExchangeData.class);
            if (parts.isEmpty() || parts.stream().anyMatch(Objects::isNull))
                throw ApiProblem.badRequest("Bitte Inhalte auswählen.");
            return EnumSet.copyOf(parts);
        }
    }

    @POST @Path("export/{format:zip|csv}") @Consumes(MediaType.APPLICATION_JSON) @Produces({"application/zip", "text/csv"})
    public Response download(Selection selection, @PathParam("format") String format) throws IOException {
        account.requireAdmin();
        if (selection == null) throw ApiProblem.badRequest("Exportauswahl fehlt.");
        var parts = selection.contents();
        boolean csv = format.equals("csv");
        if (csv && parts.size() != 1) throw ApiProblem.badRequest("Für CSV genau einen Inhalt auswählen.");
        var name = csv ? parts.iterator().next().filename : "stockify-market-data.zip";
        var plan = ExportPlan.of(parts, !csv && !Boolean.FALSE.equals(selection.includeDependencies()));
        return ExchangeFiles.download(name, file -> exchange.export(selection.ids(), plan, csv, file));
    }

    @GET @Path("templates.zip") @Produces("application/zip")
    public Response templates() throws IOException {
        account.requireAdmin();
        return ExchangeFiles.download("stockify-templates.zip", CatalogFiles::templates);
    }

    @AdminFileUpload
    @POST @Path("import/{format:zip|csv}") @Consumes({MediaType.APPLICATION_OCTET_STREAM, "text/csv", "application/zip"})
    @Produces(MediaType.APPLICATION_JSON)
    public List<CatalogExchange.DatasetSummary> upload(InputStream file, @PathParam("format") String format,
                                                        @QueryParam("preview") @DefaultValue("false") boolean preview,
                                                        @Context UriInfo uri)
            throws IOException {
        // Quarkus applies @DefaultValue to empty parameters as well as absent ones.
        // Only a genuinely omitted flag may default to a live import.
        var flags = uri.getQueryParameters().get("preview");
        if (flags != null && (flags.size() != 1 || flags.getFirst().isBlank())) {
            throw ApiProblem.badRequest("Provide a single true or false value for preview.");
        }
        account.requireAdmin();
        return ExchangeFiles.upload(file, path -> exchange.load(path, format.equals("csv"), account.ownerId(), preview));
    }
}
