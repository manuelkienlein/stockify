package de.stockify.synchronization;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;
import java.util.EnumMap;
import java.util.Locale;
import java.util.concurrent.atomic.LongAdder;

@Provider
@ApplicationScoped
@Priority(Priorities.AUTHENTICATION - 1)
public class HttpMetrics implements ContainerRequestFilter, ContainerResponseFilter {
    private static final String START = HttpMetrics.class.getName() + ".start";
    private final Counters api = new Counters();
    private final EnumMap<ProviderId, Counters> providers = new EnumMap<>(ProviderId.class);

    public HttpMetrics() {
        for (var id : ProviderId.values()) providers.put(id, new Counters());
    }

    @Override
    public void filter(ContainerRequestContext request) {
        request.setProperty(START, System.nanoTime());
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (request.getProperty(START) instanceof Long start) {
            api.record(response.getStatus(), System.nanoTime() - start);
        }
    }

    void recordProvider(ProviderId provider, int status, long elapsed) {
        providers.get(provider).record(status, elapsed);
    }

    String export() {
        var requests = new StringBuilder("# TYPE stockify_http_requests_total counter\n");
        var duration = new StringBuilder("# TYPE stockify_http_request_duration_seconds summary\n");
        api.append(requests, duration, "api");
        providers.forEach((id, counters) -> counters.append(requests, duration, id.name().toLowerCase(Locale.ROOT)));
        return requests.append(duration).toString();
    }

    // Only fixed labels. Never include request URLs, user input, credentials or exception messages.
    private static final class Counters {
        private static final String[] STATUS = {"transport_error", "1xx", "2xx", "3xx", "4xx", "5xx"};
        private final LongAdder[] requests = new LongAdder[STATUS.length];
        private final LongAdder nanos = new LongAdder();

        Counters() {
            for (int i = 0; i < requests.length; i++) requests[i] = new LongAdder();
        }

        void record(int status, long elapsed) {
            requests[status >= 100 && status < 600 ? status / 100 : 0].increment();
            nanos.add(elapsed);
        }

        void append(StringBuilder out, StringBuilder duration, String target) {
            long count = 0;
            String label = "target=\"" + target + "\"";
            for (int i = 0; i < requests.length; i++) {
                long n = requests[i].sum();
                count += n;
                out.append("stockify_http_requests_total{").append(label).append(",status=\"")
                        .append(STATUS[i]).append("\"} ").append(n).append('\n');
            }
            duration.append("stockify_http_request_duration_seconds_count{").append(label).append("} ").append(count).append('\n');
            duration.append("stockify_http_request_duration_seconds_sum{").append(label).append("} ")
                    .append(nanos.sum() / 1_000_000_000d).append('\n');
        }
    }
}
