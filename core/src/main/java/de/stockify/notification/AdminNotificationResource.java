package de.stockify.notification;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import de.stockify.notification.NotificationPublisher.Draft;
import de.stockify.notification.NotificationPublisher.Notification;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;

@TokenAccess
@Path("/api/v1/users")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AdminNotificationResource {
    @Inject AccountContext account;
    @Inject NotificationPublisher notifications;

    @POST @Path("{userId:[0-9a-fA-F-]+}/notifications")
    public RestResponse<Notification> send(@PathParam("userId") UUID id, Draft draft) {
        account.requireAdmin();
        return RestResponse.status(RestResponse.Status.CREATED, notifications.publish(id, draft));
    }
}
