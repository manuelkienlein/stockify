package de.stockify.auth;

import de.stockify.shared.ApiProblem;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.PathSegment;
import jakarta.ws.rs.ext.Provider;
import java.util.List;

@Provider
@Priority(Priorities.AUTHENTICATION)
public class ApiAccess implements ContainerRequestFilter, ContainerResponseFilter {
    @Inject Accounts accounts;
    @Inject AccountContext account;
    @Context ResourceInfo resource;

    @Override
    public void filter(ContainerRequestContext request) {
        List<PathSegment> path = request.getUriInfo().getPathSegments();
        if (!isApi(path) || request.getMethod().equals("OPTIONS")) return;
        // This endpoint has its own server-side Bearer authentication for the market import workflow.
        if (resource.getResourceClass().isAnnotationPresent(SyncAuthentication.class)) return;

        if (!request.getMethod().equals("GET") && !request.getMethod().equals("HEAD")
                && !"1".equals(request.getHeaderString("X-Stockify-Request"))) {
            throw ApiProblem.forbidden("The stockify request header is required.");
        }
        if (resource.getResourceMethod().isAnnotationPresent(PublicSessionEndpoint.class)) {
            return;
        }

        var cookie = request.getCookies().get(AuthResource.COOKIE);
        var user = accounts.findSession(cookie == null ? null : cookie.getValue());
        if (user == null) throw ApiProblem.unauthorized("Sign in to continue.");
        account.authenticate(user);

        if (path.size() > 3 && path.get(2).getPath().equals("portfolios")) {
            String portfolio = path.get(3).getPath();
            if (!portfolio.isEmpty() && !accounts.ownsPortfolio(user.id(), portfolio)) {
                throw ApiProblem.notFound("Portfolio not found.");
            }
        }
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (isApi(request.getUriInfo().getPathSegments())) {
            response.getHeaders().putSingle("Cache-Control", "no-store");
        }
    }

    private static boolean isApi(List<PathSegment> path) {
        return path.size() > 2 && path.get(0).getPath().equals("api") && path.get(1).getPath().equals("v1");
    }
}
