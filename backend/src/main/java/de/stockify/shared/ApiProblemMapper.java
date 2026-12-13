package de.stockify.shared;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public final class ApiProblemMapper implements ExceptionMapper<Exception> {
    private static final Logger LOG = Logger.getLogger(ApiProblemMapper.class);

    @Context
    UriInfo uriInfo;

    @Override
    public Response toResponse(Exception error) {
        if (error instanceof ApiProblem problem) {
            return response(Response.status(problem.status()), problem.status(), problem.title(), problem.getMessage());
        }
        if (error instanceof WebApplicationException web) {
            // REST wraps parameter conversion errors in a NotFoundException.
            if (web.getCause() instanceof ApiProblem problem) return toResponse(problem);
            Response original = web.getResponse();
            if (original.getStatus() < 400) return original;
            String title = original.getStatusInfo().getReasonPhrase();
            // Preserve protocol headers, e.g. Allow on a 405.
            return response(Response.fromResponse(original), original.getStatus(), title, title);
        }
        LOG.error("Unhandled API failure", error);
        return response(Response.serverError(), 500, "Internal Server Error", "The request could not be completed.");
    }

    private Response response(Response.ResponseBuilder builder, int status, String title, String detail) {
        var body = new ProblemDetail("about:blank", title, status, detail, uriInfo.getRequestUri().getRawPath());
        if (status == 401) builder.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return builder.type("application/problem+json").entity(body).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    public record ProblemDetail(String type, String title, int status, String detail, String instance) {}
}
