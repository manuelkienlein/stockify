package de.stockify.synchronization;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
class EodhdQuota {
    static final int SPLITS_COST = 1;
    static final int PRICES_COST = 1;
    static final int FUNDAMENTALS_COST = 10;
    private static final String PROVIDER = "EODHD";
    private final ProviderUsage usage;
    private final Clock clock;
    private final int dailyCalls;
    private final int requestsPerMinute;
    // The rolling window is process-local and bounded by the configured request limit.
    private final ArrayDeque<Instant> expirations = new ArrayDeque<>();

    @Inject
    EodhdQuota(ProviderUsage usage, @ConfigProperty(name = "stockify.market.eodhd-daily-calls") int dailyCalls,
               @ConfigProperty(name = "stockify.market.eodhd-requests-per-minute") int requestsPerMinute) {
        this(usage, dailyCalls, requestsPerMinute, Clock.systemUTC());
    }

    EodhdQuota(ProviderUsage usage, int dailyCalls, int requestsPerMinute, Clock clock) {
        if (dailyCalls < 1 || requestsPerMinute < 1 || requestsPerMinute > 1000) {
            throw new IllegalStateException("Configure positive EODHD limits and at most 1000 requests per minute.");
        }
        this.usage = usage;
        this.dailyCalls = dailyCalls;
        this.requestsPerMinute = requestsPerMinute;
        this.clock = clock;
    }

    synchronized Snapshot snapshot() {
        var balance = usage.balance(PROVIDER);
        var now = clock.instant();
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        prune(now);
        var block = balance.blockedUntil();
        return new Snapshot(dailyCalls, balance.remaining(today, dailyCalls), requestsPerMinute, expirations.size(),
            resetAt(now), block != null && block.isAfter(now) ? block : null,
            expirations.size() >= requestsPerMinute ? expirations.getFirst() : null, PRICES_COST, FUNDAMENTALS_COST);
    }

    synchronized void reserve(int cost) {
        if (cost < 1) throw new IllegalArgumentException("Invalid provider cost.");
        var now = clock.instant();
        prune(now);
        if (expirations.size() >= requestsPerMinute) {
            throw new ProviderError("MINUTE_LIMIT", "Das konfigurierte EODHD-Minutenlimit ist erreicht.");
        }
        if (!usage.debit(PROVIDER, LocalDate.ofInstant(now, ZoneOffset.UTC), now, cost, dailyCalls)) {
            throw new ProviderError("RATE_LIMITED", "EODHD pausiert oder das Tageskontingent reicht für diesen Abruf nicht aus.");
        }
        expirations.addLast(clock.instant().plusSeconds(60));
    }

    void blockUntil(Instant time) {
        usage.blockUntil(PROVIDER, time);
    }

    private void prune(Instant now) {
        while (!expirations.isEmpty() && !expirations.getFirst().isAfter(now)) expirations.removeFirst();
    }

    static Instant resetAt(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    record Snapshot(int dailyCalls, int callsRemaining, int requestsPerMinute, int requestsLastMinute,
                    Instant resetsAt, Instant blockedUntil, Instant nextMinuteRequestAt, int pricesCost, int fundamentalsCost) {}
}
