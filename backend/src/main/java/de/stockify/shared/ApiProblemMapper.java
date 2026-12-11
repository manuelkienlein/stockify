package de.stockify.shared;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public final class ApiProblemMapper implements ExceptionMapper<ApiProblem> {
    @Context
    UriInfo uriInfo;

    @Override
    public Response toResponse(ApiProblem problem) {
        var body = new ProblemDetail("about:blank", problem.title(), problem.status(),
                problem.getMessage(), uriInfo.getRequestUri().getRawPath());
        return Response.status(problem.status()).type("application/problem+json").entity(body).build();
    }

    public record ProblemDetail(String type, String title, int status, String detail, String instance) {}
}
