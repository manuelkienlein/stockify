package de.stockify.pricealert;

import de.stockify.marketdata.MarketValidation;
import de.stockify.notification.NotificationPublisher;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.pricealert.PriceAlerts.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
class PriceAlertService {
    @Inject DataSource database;
    @Inject NotificationPublisher notifications;

    private static final String ALERTS = """
            SELECT a.id, a.user_id, a.instrument_id, i.name, i.symbol, c.code AS currency, a.rule,
                   CASE WHEN a.rule='DRAWDOWN' OR a.triggered_at IS NOT NULL THEN a.threshold
                        ELSE split_adjusted_price(a.instrument_id, a.basis_date, a.threshold) END AS target,
                   a.quote_date, a.close_price, a.peak_price, a.triggered_at
            FROM price_alert a JOIN instrument i ON i.id=a.instrument_id JOIN currency c ON c.id=a.currency_id
            """;

    record Series(String instrumentId, String currency) {}
    private record Owned(UUID userId, Alert alert) {}

    List<Alert> list(UUID owner) {
        return rows(database, ALERTS + " WHERE a.user_id=? ORDER BY a.triggered_at IS NOT NULL, a.created_at DESC, a.id",
                PriceAlertService::alert, owner);
    }

    List<Quote> quotes(String instrumentId) {
        var result = rows(database, """
                WITH currencies AS (
                    SELECT DISTINCT currency FROM price_feed_details WHERE instrument_id=?
                    UNION SELECT currency_code(currency_id) FROM instrument WHERE id=?
                )
                SELECT c.currency, h.quote_date, h.close_price, h.peak_price FROM currencies c
                LEFT JOIN LATERAL price_alert_latest(?, c.currency) q ON true
                LEFT JOIN LATERAL price_alert_history(?, c.currency, q.quote_date) h ON h.quote_date=q.quote_date
                ORDER BY h.quote_date DESC NULLS LAST, c.currency
                """, PriceAlertService::quote, MarketValidation.instrumentId(instrumentId), instrumentId,
                instrumentId, instrumentId);
        if (result.isEmpty()) throw ApiProblem.notFound("Instrument not found.");
        return result;
    }

    @Transactional
    public Alert save(UUID owner, UUID id, Input input) {
        var values = validate(input);
        if (id != null) {
            var previous = rows(database, ALERTS + " WHERE a.user_id=? AND a.id=? FOR UPDATE OF a",
                    PriceAlertService::alert, owner, id).stream().findFirst().orElseThrow(PriceAlertService::missing);
            if (previous.triggeredAt() != null) throw ApiProblem.conflict("This alert has already fired.");
            if (!previous.instrumentId().equals(values.instrumentId())) {
                throw ApiProblem.badRequest("Cannot change the instrument.");
            }
        }
        var latest = quotes(values.instrumentId()).stream().filter(q -> q.currency().equals(values.currency()))
                .findFirst().orElseThrow(() -> ApiProblem.badRequest("Currency unavailable for this instrument."));
        UUID key = id == null ? UUID.randomUUID() : id;
        try (var connection = database.getConnection()) {
            if (id == null) {
                update(connection, """
                        INSERT INTO price_alert (id, user_id, instrument_id, currency_id, rule, threshold)
                        VALUES (?, ?, ?, (SELECT id FROM currency WHERE code=?), ?, ?)
                        """, key, owner, values.instrumentId(), values.currency(), values.rule().name(), values.threshold());
            } else {
                update(connection, """
                        UPDATE price_alert SET currency_id=(SELECT id FROM currency WHERE code=?), rule=?, threshold=?,
                            basis_date=current_date, checked_at=NULL, quote_date=NULL, close_price=NULL, peak_price=NULL
                        WHERE user_id=? AND id=?
                        """, values.currency(), values.rule().name(), values.threshold(), owner, key);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save price alert", e);
        }
        var saved = get(owner, key);
        if (latest.date() == null) return saved;
        evaluate(owner, saved, List.of(latest));
        return get(owner, key);
    }

    private Alert get(UUID owner, UUID id) {
        return rows(database, ALERTS + " WHERE a.user_id=? AND a.id=?", PriceAlertService::alert, owner, id).getFirst();
    }

    void delete(UUID owner, UUID id) {
        if (rows(database, "DELETE FROM price_alert WHERE user_id=? AND id=? RETURNING id",
                row -> row.getObject(1, UUID.class), owner, id).isEmpty()) throw missing();
    }

    // One inexpensive latest-price check per active series, regardless of subscriber count.
    // Revisit drawdowns periodically in case a backfill changed only the historical peak.
    List<Series> due() {
        return rows(database, """
                WITH active AS MATERIALIZED (
                    SELECT DISTINCT instrument_id, currency_id FROM price_alert WHERE triggered_at IS NULL
                ), latest AS MATERIALIZED (
                    SELECT s.*, c.code, q.* FROM active s JOIN currency c ON c.id=s.currency_id
                    CROSS JOIN LATERAL price_alert_latest(s.instrument_id,c.code) q
                )
                SELECT l.instrument_id,l.code FROM latest l WHERE EXISTS (
                    SELECT FROM price_alert a WHERE a.triggered_at IS NULL AND a.instrument_id=l.instrument_id
                      AND a.currency_id=l.currency_id AND (a.quote_date IS NULL OR a.quote_date<l.quote_date
                        OR (a.quote_date=l.quote_date AND (a.close_price<>l.close_price
                            OR (a.rule='DRAWDOWN' AND a.checked_at<now()-interval '1 hour'))))
                )
                """, row -> new Series(row.getString(1), row.getString(2)));
    }

    @Transactional
    public void check(Series series) {
        // Keep the lock, checkpoint and inbox insert in the same transaction across Core replicas.
        var active = rows(database, ALERTS + """
                WHERE a.instrument_id=? AND c.code=? AND a.triggered_at IS NULL
                ORDER BY a.id FOR UPDATE OF a SKIP LOCKED
                """, row -> new Owned(row.getObject("user_id", UUID.class), alert(row)),
                series.instrumentId(), series.currency());
        if (active.isEmpty()) return;
        var since = active.stream().map(a -> a.alert.quote().date()).filter(java.util.Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
        var prices = rows(database, """
                SELECT ?::varchar AS currency, h.* FROM price_alert_history(?, ?,
                    coalesce(?::date, (SELECT quote_date FROM price_alert_latest(?, ?)))) h ORDER BY h.quote_date
                """, PriceAlertService::quote, series.currency(), series.instrumentId(), series.currency(),
                since, series.instrumentId(), series.currency());
        if (prices.isEmpty()) return;
        for (var entry : active) {
            var last = entry.alert.quote().date();
            if (last == null || !prices.getLast().date().isBefore(last)) evaluate(entry.userId, entry.alert, prices);
        }
    }

    private void evaluate(UUID owner, Alert alert, List<Quote> prices) {
        var hit = alert.firstHit(prices);
        var snapshot = hit == null ? prices.getLast() : hit;
        // Preserve the original split basis while active so a late split correction can be applied.
        // Freeze the effective threshold in the history only when the alert actually fires.
        try (var connection = database.getConnection()) {
            update(connection, """
                    UPDATE price_alert SET quote_date=?, close_price=?, peak_price=?, checked_at=now(),
                        triggered_at=CASE WHEN ? THEN now() END, threshold=coalesce(?::numeric, threshold)
                    WHERE id=? AND user_id=?
                    """, snapshot.date(), snapshot.close(), snapshot.peak(), hit != null,
                    hit == null ? null : alert.threshold(), alert.id(), owner);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot evaluate price alert", e);
        }
        if (hit != null) notifications.publish(owner, alert.message(hit));
    }

    private static Quote quote(ResultSet row) throws SQLException {
        return new Quote(row.getString("currency"), row.getObject("quote_date", LocalDate.class),
                row.getBigDecimal("close_price"), row.getBigDecimal("peak_price"));
    }

    private static Alert alert(ResultSet row) throws SQLException {
        var fired = row.getTimestamp("triggered_at");
        return new Alert(row.getObject("id", UUID.class), row.getString("instrument_id"), row.getString("name"),
                row.getString("symbol"), Rule.valueOf(row.getString("rule")), row.getBigDecimal("target"),
                quote(row), fired == null ? null : fired.toInstant());
    }

    private static ApiProblem missing() {
        return ApiProblem.notFound("Price alert not found.");
    }
}
