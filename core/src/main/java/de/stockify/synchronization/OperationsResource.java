package de.stockify.synchronization;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.lang.management.ManagementFactory;

@TokenAccess
@Path("/api/v1/admin/metrics")
@Produces(MediaType.TEXT_PLAIN)
public class OperationsResource {
    @Inject AccountContext account;
    @Inject HttpMetrics http;
    @Inject EodhdQuota quota;
    @Inject SyncJobs jobs;

    @GET
    public String metrics() {
        account.requireAdmin();
        return http.export() + gauges(quota.snapshot(), jobs.statistics());
    }

    static String gauges(EodhdQuota.Snapshot quota, SyncJobs.Statistics jobs) {
        var out = new StringBuilder();
        gauge(out, "jvm_uptime_seconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000);
        gauge(out, "jvm_heap_used_bytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        gauge(out, "eodhd_daily_credits_limit", quota.dailyCalls());
        gauge(out, "eodhd_daily_credits_remaining", quota.callsRemaining());
        gauge(out, "eodhd_minute_requests_limit", quota.requestsPerMinute());
        gauge(out, "eodhd_minute_requests", quota.requestsLastMinute());
        gauge(out, "eodhd_blocked_until_seconds", quota.blockedUntil() == null ? 0 : quota.blockedUntil().getEpochSecond());
        gauge(out, "sync_running", jobs.running());
        gauge(out, "sync_pending_items", jobs.pending());
        gauge(out, "sync_expired_leases", jobs.expiredLeases());
        gauge(out, "sync_stopped_last_day", jobs.stopped());
        gauge(out, "sync_failed_items_last_day", jobs.failed());
        gauge(out, "sync_last_success_timestamp_seconds", jobs.lastSuccess());
        return out.toString();
    }

    private static void gauge(StringBuilder out, String name, long value) {
        out.append("# TYPE stockify_").append(name).append(" gauge\nstockify_")
                .append(name).append(' ').append(value).append('\n');
    }
}
