package de.stockify.synchronization;

import java.time.Instant;
import org.junit.jupiter.api.Test;

import static de.stockify.synchronization.ProviderId.*;
import static org.junit.jupiter.api.Assertions.*;

class OperationsTest {
    @Test
    void countsTransportFailuresAndStatusFamiliesWithDurationInSeconds() {
        var metrics = new HttpMetrics();
        metrics.recordProvider(EODHD, 200, 200_000_000);
        metrics.recordProvider(EODHD, 429, 300_000_000);
        metrics.recordProvider(SEC, 0, 100_000_000);
        String output = metrics.export();
        assertTrue(output.contains("stockify_http_requests_total{target=\"sec\",status=\"transport_error\"} 1\n"));
        assertTrue(output.contains("stockify_http_requests_total{target=\"eodhd\",status=\"4xx\"} 1\n"));
        assertTrue(output.contains("stockify_http_request_duration_seconds_count{target=\"eodhd\"} 2\n"));
        assertTrue(output.contains("stockify_http_request_duration_seconds_sum{target=\"eodhd\"} 0.5\n"));
        assertEquals(output, metrics.export());
    }

    @Test
    void exportsQuotaAndJobGaugesWithNoIdentifiers() {
        var quota = new EodhdQuota.Snapshot(100, 89, 15, 2, Instant.EPOCH, Instant.ofEpochSecond(123), null, 1, 10);
        var stats = new SyncJobs.Statistics(1, 5, 0, 2, 3, 444);
        var output = OperationsResource.gauges(quota, stats);
        assertTrue(output.contains("stockify_eodhd_daily_credits_remaining 89\n"));
        assertTrue(output.contains("stockify_eodhd_blocked_until_seconds 123\n"));
        assertTrue(output.contains("stockify_sync_pending_items 5\n"));
        assertTrue(output.contains("stockify_sync_last_success_timestamp_seconds 444\n"));
        assertTrue(output.lines().allMatch(line -> line.matches("(# TYPE )?stockify_[a-z_]+ (gauge|[0-9]+)")));
    }
}
