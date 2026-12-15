package de.stockify.synchronization;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Only expose operational data used by the admin view, never a raw upstream response. */
public record MarketDataStatus(Instant asOf, long activePriceFeeds, long duePriceFeeds, long dueSplitChecks,
                               long stalePriceFeeds, Budget eodhd, List<Schedule> sync) {
    public record Budget(long dailyLimit, long unitsUsedToday, long reserve, long remaining,
                         long priceUnits, long fundamentalUnits, Instant blockedUntil) {}
    public record Schedule(String scope, long running, long queued, long failedRuns, long partial, long deferred,
                           Instant lastSuccessfulRun, Instant lastFailure, Instant nextScheduledAt) {}

    static MarketDataStatus read(JsonNode data) {
        var quota = data.path("eodhd");
        var budget = new Budget(count(quota, "dailyLimit"), count(quota, "unitsUsedToday"), count(quota, "reserve"),
                count(quota, "remaining"), count(quota, "priceUnits"), count(quota, "fundamentalUnits"),
                date(quota, "blockedUntil"));
        var schedules = new ArrayList<Schedule>();
        if (!data.path("sync").isArray() || !data.hasNonNull("asOf")) throw MarketDataClient.invalid();
        for (var item : data.path("sync")) {
            String scope = item.path("scope").asText();
            if (!Set.of("prices", "sec", "eodhd", "fx").contains(scope)) continue;
            schedules.add(new Schedule(scope, count(item, "running"), count(item, "queued"), count(item, "failedRuns"),
                    count(item, "partial"), count(item, "deferred"), date(item, "lastSuccessfulRun"),
                    date(item, "lastFailure"), date(item, "nextScheduledAt")));
        }
        return new MarketDataStatus(date(data, "asOf"), count(data, "activePriceFeeds"), count(data, "duePriceFeeds"),
                count(data, "dueSplitChecks"), count(data, "stalePriceFeeds"), budget, List.copyOf(schedules));
    }

    private static long count(JsonNode row, String field) {
        var value = row.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw MarketDataClient.invalid();
        return value.longValue();
    }

    private static Instant date(JsonNode row, String field) {
        if (!row.hasNonNull(field)) return null;
        try {
            return Instant.parse(row.path(field).asText());
        } catch (DateTimeException e) {
            throw MarketDataClient.invalid();
        }
    }
}
