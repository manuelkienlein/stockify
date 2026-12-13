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
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.ext.Provider;

@Provider
@Priority(Priorities.AUTHENTICATION)
public class ApiAccess implements ContainerRequestFilter, ContainerResponseFilter {
    @Inject Accounts accounts;
    @Inject AccessTokens tokens;
    @Inject AccountContext account;
    @Context ResourceInfo resource;

    @Override
    public void filter(ContainerRequestContext request) {
        if (request.getMethod().equals("OPTIONS")) return;
        // The provider sync key never authenticates an account.
        if (resource.getResourceClass().isAnnotationPresent(SyncAuthentication.class)) return;

        boolean read = request.getMethod().equals("GET") || request.getMethod().equals("HEAD");
        String authorization = request.getHeaderString(HttpHeaders.AUTHORIZATION);
        if (authorization != null) {
            // Never fall back to a cookie if explicit credentials are invalid or insufficient.
            var principal = tokens.authenticate(authorization);
            TokenAccess access = resource.getResourceMethod().getAnnotation(TokenAccess.class);
            if (access == null) access = resource.getResourceClass().getAnnotation(TokenAccess.class);
            if (access == null || !principal.scope().allows(access.value(), read)) {
                throw ApiProblem.forbidden("This access token does not allow the requested operation.");
            }
            account.authenticate(principal.user(), principal.scope());
        } else {
            if (!read && !"1".equals(request.getHeaderString("X-Stockify-Request"))) {
                throw ApiProblem.forbidden("The stockify request header is required.");
            }
            if (resource.getResourceMethod().isAnnotationPresent(PublicSessionEndpoint.class)) return;
            var cookie = request.getCookies().get(AuthResource.COOKIE);
            var user = accounts.findSession(cookie == null ? null : cookie.getValue());
            if (user == null) throw ApiProblem.unauthorized("Sign in to continue.");
            account.authenticate(user, null);
        }

        String portfolio = request.getUriInfo().getPathParameters().getFirst("portfolioId");
        if (portfolio != null && !accounts.ownsPortfolio(account.ownerId(), portfolio)) {
            throw ApiProblem.notFound("Portfolio not found.");
        }
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        response.getHeaders().putSingle(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
