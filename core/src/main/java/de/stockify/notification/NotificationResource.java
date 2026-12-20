package de.stockify.notification;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.notification.NotificationPublisher.Notification;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.UUID;

@TokenAccess
@Path("/api/v1/users/me/notifications")
@Produces(MediaType.APPLICATION_JSON)
public class NotificationResource {
    @Inject AccountContext account;
    @Inject NotificationInbox inbox;

    public record ReadState(Boolean read) {}

    @GET
    public List<Notification> list(@QueryParam("unreadOnly") @DefaultValue("false") boolean unreadOnly,
                                   @QueryParam("limit") @DefaultValue("25") int limit,
                                   @QueryParam("offset") @DefaultValue("0") int offset) {
        return inbox.list(account.ownerId(), unreadOnly, limit, offset);
    }

    @GET @Path("unread-count")
    public long unreadCount() {
        return inbox.unreadCount(account.ownerId());
    }

    @PUT @Path("read")
    public void markAllRead() {
        inbox.markAllRead(account.ownerId());
    }

    @PUT @Path("{notificationId}/read")
    @Consumes(MediaType.APPLICATION_JSON)
    public void setRead(@PathParam("notificationId") UUID id, ReadState state) {
        if (state == null || state.read() == null) throw ApiProblem.badRequest("Read state is required.");
        inbox.setRead(account.ownerId(), id, state.read());
    }

    @DELETE @Path("{notificationId}")
    public void delete(@PathParam("notificationId") UUID id) {
        inbox.delete(account.ownerId(), id);
    }
}
