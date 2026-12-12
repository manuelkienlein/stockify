package de.stockify.exchange;

import de.stockify.auth.AccountContext;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.EnumSet;
import java.util.List;

@Path("/api/v1/catalog/exchange")
public class CatalogExchangeResource {
    private final AccountContext account;
    private final CatalogExchange exchange;

    @Inject
    public CatalogExchangeResource(AccountContext account, CatalogExchange exchange) {
        this.account = account;
        this.exchange = exchange;
    }

    public record Selection(List<String> ids, List<CatalogExchangeData> parts) {}

    @POST @Path("export/zip") @Consumes(MediaType.APPLICATION_JSON) @Produces("application/zip")
    public Response download(Selection selection) throws IOException {
        account.requireAdmin();
        if (selection == null || selection.ids() == null) throw ApiProblem.badRequest("Instrumentenauswahl fehlt.");
        var parts = EnumSet.allOf(CatalogExchangeData.class);
        if (selection.parts() != null) {
            if (selection.parts().isEmpty() || selection.parts().stream().anyMatch(java.util.Objects::isNull)) throw ApiProblem.badRequest("Bitte ZIP-Inhalte auswählen.");
            parts = EnumSet.copyOf(selection.parts());
        }
        var path = Files.createTempFile("stockify-export-", ".zip");
        try {
            exchange.export(selection.ids(), parts, path);
            long size = Files.size(path);
            return Response.ok(Files.newInputStream(path, StandardOpenOption.READ, StandardOpenOption.DELETE_ON_CLOSE))
                    .header("Content-Length", size)
                    .header("Content-Disposition", "attachment; filename=stockify-katalog.zip").build();
        } catch (RuntimeException | IOException e) {
            Files.deleteIfExists(path);
            throw e;
        }
    }

    @de.stockify.shared.CatalogArchiveUpload
    @POST @Path("import/zip") @Consumes(MediaType.APPLICATION_OCTET_STREAM) @Produces(MediaType.APPLICATION_JSON)
    public CatalogExchange.Result upload(InputStream file) throws IOException {
        account.requireAdmin();
        var path = Files.createTempFile("stockify-import-", ".zip");
        try {
            try (var out = Files.newOutputStream(path)) {
                file.transferTo(CatalogExchange.bounded(out, CatalogExchange.FILE_LIMIT));
            }
            return exchange.load(path);
        } finally {
            Files.deleteIfExists(path);
        }
    }
}
