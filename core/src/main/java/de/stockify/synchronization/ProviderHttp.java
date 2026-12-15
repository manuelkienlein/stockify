package de.stockify.synchronization;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@ApplicationScoped
class ProviderHttp {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final HttpMetrics metrics;

    @Inject
    ProviderHttp(HttpMetrics metrics) {
        this.metrics = metrics;
    }

    HttpResponse<byte[]> send(ProviderId provider, HttpRequest request, long maxBytes)
            throws IOException, InterruptedException {
        long start = System.nanoTime();
        int status = 0;
        try {
            var response = client.send(request, _ ->
                    HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), maxBytes));
            status = response.statusCode();
            return response;
        } finally {
            metrics.recordProvider(provider, status, System.nanoTime() - start);
        }
    }

    <T> HttpResponse<T> sendMarketData(HttpRequest request, HttpResponse.BodyHandler<T> body)
            throws IOException, InterruptedException {
        return client.send(request, body);
    }

    @PreDestroy
    void stop() {
        client.shutdownNow();
    }
}
