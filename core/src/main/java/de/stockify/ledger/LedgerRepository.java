package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.marketdata.MarketModels.InstrumentKind;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class LedgerRepository {
    private static final String ENTRY_COLUMNS = """
        id, sequence, portfolio_id, instrument_id, booking_date, booked_at, type, amount,
        fee, quantity, unit_price, currency_code(currency_id) AS currency, source, external_reference, note, import_batch_id,
        corporate_action_id, currency_code(original_currency_id) AS original_currency, original_amount,
        original_fee, original_unit_price, exchange_rate
        """;
    private static final String INSERT_ENTRY = """
        INSERT INTO ledger_entry (id, portfolio_id, instrument_id, booking_date, booked_at, type, amount,
                                  fee, quantity, unit_price, currency_id, source, external_reference, note, import_batch_id,
                                  original_currency_id,original_amount,original_fee,original_unit_price,exchange_rate,corporate_action_id,settlement_scale)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, resolve_currency(?), ?, ?, ?, ?, resolve_currency(?), ?, ?, ?, ?, ?, ?)
        """;
    private final DataSource dataSource;

    @Inject
    LedgerRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @FunctionalInterface
    interface Operation<T> {
        T execute(Connection connection) throws SQLException;
    }

    <T> T withConnection(Operation<T> operation) {
        try (Connection connection = dataSource.getConnection()) {
            return operation.execute(connection);
        } catch (SQLException exception) {
            if ("P6001".equals(exception.getSQLState()))
                throw ApiProblem.conflict("Diese Änderung betrifft einen gebuchten Split. Prüfe den Bestand und storniere den betroffenen Split vor der Korrektur.");
            if ("23514".equals(exception.getSQLState()))
                throw ApiProblem.badRequest("Unbekannte Währung oder ungültige Buchungsdaten.");
            throw new IllegalStateException("Ledger database operation failed", exception);
        }
    }

    List<Portfolio> portfolios(Connection connection, UUID ownerId) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT id, name, currency_code(base_currency_id) AS base_currency, created_at FROM portfolio WHERE owner_id = ? ORDER BY name, id
            """)) {
            statement.setObject(1, ownerId);
            List<Portfolio> results = new ArrayList<>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    results.add(portfolio(rows));
                }
            }
            return List.copyOf(results);
        }
    }

    Optional<Portfolio> portfolio(Connection connection, String id, boolean lock) throws SQLException {
        String query = "SELECT id, name, currency_code(base_currency_id) AS base_currency, created_at FROM portfolio WHERE id = ?";
        if (lock) {
            query += " FOR UPDATE";
        }
        try (var statement = connection.prepareStatement(query)) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(portfolio(rows)) : Optional.empty();
            }
        }
    }

    Optional<Portfolio> insertPortfolio(Connection connection, UUID ownerId, PortfolioInput input) throws SQLException {
        try (var statement = connection.prepareStatement("""
            INSERT INTO portfolio (id, name, base_currency_id, owner_id) VALUES (?, ?, resolve_currency(?), ?)
            ON CONFLICT (id) DO NOTHING RETURNING id, name, currency_code(base_currency_id) AS base_currency, created_at
            """)) {
            statement.setString(1, input.id());
            statement.setString(2, input.name());
            statement.setString(3, input.baseCurrency());
            statement.setObject(4, ownerId);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(portfolio(rows)) : Optional.empty();
            }
        }
    }

    Portfolio renamePortfolio(Connection connection, UUID ownerId, String id, String name) throws SQLException {
        try (var statement = connection.prepareStatement("""
            UPDATE portfolio SET name = ? WHERE id = ? AND owner_id = ?
            RETURNING id, name, currency_code(base_currency_id) AS base_currency, created_at
            """)) {
            statement.setString(1, name);
            statement.setString(2, id);
            statement.setObject(3, ownerId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw ApiProblem.notFound("Depot nicht gefunden.");
                return portfolio(rows);
            }
        }
    }

    void deleteEmptyPortfolio(Connection connection, UUID ownerId, String id) throws SQLException {
        // The active portfolio FK is deferred. Serialize this check with changes to the selection.
        try (var lock = connection.prepareStatement("SELECT portfolio_id FROM \"user\" WHERE id = ? FOR UPDATE")) {
            lock.setObject(1, ownerId);
            try (var rows = lock.executeQuery()) {
                if (!rows.next()) throw ApiProblem.notFound("Benutzer nicht gefunden.");
                if (id.equals(rows.getString(1))) throw ApiProblem.conflict("Wähle zuerst ein anderes Depot aus.");
            }
        }
        // Non-cascading foreign keys also protect cancelled entries and concurrent writes.
        try (var statement = connection.prepareStatement("DELETE FROM portfolio WHERE id = ? AND owner_id = ?")) {
            statement.setString(1, id);
            statement.setObject(2, ownerId);
            if (statement.executeUpdate() == 0) throw ApiProblem.notFound("Depot nicht gefunden.");
        } catch (SQLException ex) {
            if ("23503".equals(ex.getSQLState())) {
                throw ApiProblem.conflict("Das Depot enthält noch Buchungen, Importe oder Watchlist-Einträge.");
            }
            throw ex;
        }
    }

    LedgerOverview overview(Connection connection, String portfolioId) throws SQLException {
        String sql = """
            SELECT count(*) AS total, min(booking_date) AS first_date,
                   coalesce(sum(amount) FILTER (WHERE type = 'BUY'), 0) AS buys,
                   coalesce(sum(amount) FILTER (WHERE type = 'SELL'), 0) AS sales,
                   coalesce(sum(amount) FILTER (WHERE type IN ('DIVIDEND', 'INTEREST')), 0) AS income,
                   coalesce(array_agg(DISTINCT booking_year ORDER BY booking_year DESC), '{}'::int[]) AS years,
                   coalesce(array_agg(DISTINCT instrument_id::text ORDER BY instrument_id::text)
                       FILTER (WHERE instrument_id IS NOT NULL), '{}'::text[]) AS instruments
            FROM (SELECT booking_date, extract(year FROM booking_date)::int AS booking_year, instrument_id, type, amount
                  FROM ledger_entry WHERE portfolio_id = ? AND voided_at IS NULL) active
            """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, portfolioId);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return new LedgerOverview(rows.getLong("total"), rows.getBigDecimal("buys"),
                    rows.getBigDecimal("sales"), rows.getBigDecimal("income"), rows.getObject("first_date", LocalDate.class),
                    List.of((Integer[]) rows.getArray("years").getArray()),
                    List.of((String[]) rows.getArray("instruments").getArray()));
            }
        }
    }

    EntryPage entries(Connection connection, String portfolioId, EntryFilter filter) throws SQLException {
        StringBuilder conditions = new StringBuilder(" WHERE portfolio_id = ? AND voided_at IS NULL");
        List<Object> parameters = new ArrayList<>();
        parameters.add(portfolioId);
        addFilter(conditions, parameters, " AND booking_date >= ?", filter.from());
        addFilter(conditions, parameters, " AND booking_date <= ?", filter.to());
        addFilter(conditions, parameters, " AND type = ?", filter.type() == null ? null : filter.type().name());
        addFilter(conditions, parameters, " AND instrument_id = ?", filter.instrumentId());
        addFilter(conditions, parameters, """
             AND strpos(lower(concat_ws(' ', instrument_id, note, external_reference,
                 CASE WHEN source = 'MANUAL' THEN 'Manuell' WHEN external_reference LIKE 'tr:%'
                      THEN 'Trade Republic' ELSE 'CSV' END,
                 CASE type WHEN 'BUY' THEN 'Kauf' WHEN 'SELL' THEN 'Verkauf' WHEN 'DIVIDEND' THEN 'Dividende'
                      WHEN 'INTEREST' THEN 'Zinsen' WHEN 'DEPOSIT' THEN 'Einzahlung' WHEN 'WITHDRAWAL' THEN 'Auszahlung'
                      WHEN 'FEE' THEN 'Gebühr' WHEN 'TAX' THEN 'Steuer' WHEN 'TAX_REFUND' THEN 'Steuererstattung'
                      WHEN 'SPLIT' THEN 'Aktiensplit' END,
                 (SELECT concat_ws(' ', i.name, i.isin, i.symbol) FROM instrument i WHERE i.id = ledger_entry.instrument_id)
             )), lower(?)) > 0
            """, filter.query());
        String order = filter.newestFirst()
            ? "booking_date DESC, (corporate_action_id IS NULL) DESC, booked_at DESC NULLS FIRST, sequence DESC"
            : "booking_date, (corporate_action_id IS NULL), booked_at NULLS LAST, sequence";
        String sql = """
            WITH filtered AS (SELECT * FROM ledger_entry %s)
            SELECT page.*, result.total, result.net_amount
            FROM (
                SELECT count(*) AS total,
                       coalesce(sum(CASE WHEN type IN ('BUY', 'WITHDRAWAL', 'TAX', 'FEE') THEN -amount
                                         WHEN type = 'SPLIT' THEN 0 ELSE amount END - fee), 0) AS net_amount
                FROM filtered
            ) result
            LEFT JOIN LATERAL (
                SELECT %s FROM filtered ORDER BY %s LIMIT ? OFFSET ?
            ) page ON true
            ORDER BY %s
            """.formatted(conditions, ENTRY_COLUMNS, order, order);
        parameters.add(filter.limit());
        parameters.add(filter.offset());
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.size(); i++) {
                statement.setObject(i + 1, parameters.get(i));
            }
            try (var rows = statement.executeQuery()) {
                List<Entry> items = new ArrayList<>();
                long total = 0;
                BigDecimal net = BigDecimal.ZERO;
                while (rows.next()) {
                    total = rows.getLong("total");
                    net = rows.getBigDecimal("net_amount");
                    if (rows.getObject("id") != null) {
                        items.add(entry(rows));
                    }
                }
                return new EntryPage(List.copyOf(items), total, filter.limit(), filter.offset(), net);
            }
        }
    }

    Optional<Entry> entry(Connection connection, String portfolioId, UUID id) throws SQLException {
        String sql = "SELECT " + ENTRY_COLUMNS + " FROM ledger_entry WHERE portfolio_id = ? AND id = ? AND voided_at IS NULL";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, portfolioId);
            statement.setObject(2, id);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(entry(rows)) : Optional.empty();
            }
        }
    }

    Map<String, Entry> existingByReference(Connection connection, String portfolioId, Source source, Collection<String> references)
        throws SQLException {
        if (references.isEmpty()) {
            return Map.of();
        }
        String sourceFilter = source == Source.MANUAL ? "source = ?" : """
            (source = ? OR (source <> 'MANUAL'
                AND (external_reference LIKE 'tr:%' OR external_reference LIKE 'stockify:%')))
            """;
        String sql = "SELECT " + ENTRY_COLUMNS + """
            FROM ledger_entry
            WHERE portfolio_id = ? AND (%s) AND external_reference = ANY (?) AND voided_at IS NULL
            ORDER BY (source = 'TRADE_REPUBLIC') DESC, sequence
            """.formatted(sourceFilter);
        var array = connection.createArrayOf("varchar", references.toArray());
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, portfolioId);
            statement.setString(2, source.name());
            statement.setArray(3, array);
            try (var rows = statement.executeQuery()) {
                Map<String, Entry> results = new HashMap<>();
                while (rows.next()) {
                    Entry entry = entry(rows);
                    results.putIfAbsent(entry.externalReference(), entry);
                }
                return results;
            }
        } finally {
            array.free();
        }
    }

    Map<UUID, EntryInput> existingById(Connection connection, String portfolioId, Collection<UUID> ids) throws SQLException {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String sql = "SELECT " + ENTRY_COLUMNS + """
            FROM ledger_entry WHERE portfolio_id = ? AND id = ANY (?) AND voided_at IS NULL
            """;
        var array = connection.createArrayOf("uuid", ids.toArray(UUID[]::new));
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, portfolioId);
            statement.setArray(2, array);
            try (var rows = statement.executeQuery()) {
                Map<UUID, EntryInput> results = new HashMap<>();
                while (rows.next()) {
                    Entry entry = entry(rows);
                    results.put(entry.id(), entry.input());
                }
                return results;
            }
        } finally {
            array.free();
        }
    }

    Entry insertManual(Connection connection, String portfolioId, EntryInput input, Settlement settlement, UUID actionId)
            throws SQLException {
        try (var statement = connection.prepareStatement(INSERT_ENTRY + " RETURNING " + ENTRY_COLUMNS)) {
            bindInsert(statement, portfolioId, Source.MANUAL, null, input, settlement, actionId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new IllegalStateException("Inserted manual transaction did not return a row");
                }
                return entry(rows);
            }
        }
    }

    List<Split> splits(Connection connection, String portfolioId) throws SQLException {
        var result = new ArrayList<Split>();
        try (var stmt=connection.prepareStatement("SELECT * FROM portfolio_splits(?) ORDER BY ex_date,instrument_id")) {
            stmt.setString(1,portfolioId);
            try (var rows=stmt.executeQuery()) {
                while (rows.next()) result.add(new Split(rows.getObject("action_id",UUID.class),rows.getString("instrument_id"),
                    rows.getObject("ex_date",LocalDate.class),rows.getInt("new_units"),rows.getInt("old_units"),
                    rows.getString("provider_source"),rows.getBigDecimal("before_units").stripTrailingZeros().toPlainString(),
                    rows.getBigDecimal("after_units").stripTrailingZeros().toPlainString(),rows.getString("state"),
                    rows.getObject("entry_id",UUID.class)));
            }
        }
        return result;
    }

    void insertImported(Connection connection, String portfolioId, Source source, UUID batchId, List<EntryInput> inputs)
        throws SQLException {
        if (inputs.isEmpty()) {
            return;
        }
        try (var statement = connection.prepareStatement(INSERT_ENTRY)) {
            for (EntryInput input : inputs) {
                bindInsert(statement, portfolioId, source, batchId, input, null, null);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    boolean voidEntry(Connection connection, String portfolioId, UUID id, UUID userId, String reason) throws SQLException {
        try (var statement = connection.prepareStatement("""
            UPDATE ledger_entry SET voided_at = CURRENT_TIMESTAMP, voided_by = ?, void_reason = ?
            WHERE portfolio_id = ? AND id = ? AND voided_at IS NULL
            """)) {
            statement.setObject(1, userId);
            statement.setString(2, reason);
            statement.setString(3, portfolioId);
            statement.setObject(4, id);
            return statement.executeUpdate() == 1;
        }
    }

    record BrokerKey(String id, String name) {}

    Map<BrokerKey, String> brokerAliases(Connection connection, Source source, Collection<String> ids) throws SQLException {
        if (ids.isEmpty()) return Map.of();
        String sql = """
            SELECT broker_id, broker_name, instrument_id FROM instrument_broker_alias
            WHERE source = ? AND broker_id = ANY (?)
            """;
        var array = connection.createArrayOf("varchar", ids.toArray());
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, source.name());
            statement.setArray(2, array);
            try (var rows = statement.executeQuery()) {
                var result = new HashMap<BrokerKey, String>();
                while (rows.next()) {
                    var key = new BrokerKey(rows.getString("broker_id"), rows.getString("broker_name"));
                    result.put(key, rows.getString("instrument_id"));
                }
                return result;
            }
        } finally {
            array.free();
        }
    }

    Map<String, InstrumentInput> instruments(Connection connection, Collection<String> ids, Collection<String> isins)
        throws SQLException {
        return instruments(connection, ids, isins, List.of());
    }

    Map<String, InstrumentInput> instruments(Connection connection, Collection<String> ids, Collection<String> isins,
                                             Collection<String> coins) throws SQLException {
        if (ids.isEmpty() && isins.isEmpty() && coins.isEmpty()) {
            return Map.of();
        }
        var idArray = connection.createArrayOf("varchar", ids.toArray());
        var isinArray = connection.createArrayOf("varchar", isins.toArray());
        var coinArray = connection.createArrayOf("varchar", coins.toArray());
        try (var statement = connection.prepareStatement("""
            SELECT id, isin, symbol, name, kind, currency_code(currency_id) AS currency, (SELECT name FROM sector WHERE id=instrument.sector_id) sector,
                   (SELECT name FROM country WHERE id=instrument.country_id) country FROM instrument
            WHERE id = ANY (?) OR isin = ANY (?)
               OR (kind='CRYPTO' AND isin IS NULL AND upper(symbol) = ANY (?))
            """)) {
            statement.setArray(1, idArray);
            statement.setArray(2, isinArray);
            statement.setArray(3, coinArray);
            try (var rows = statement.executeQuery()) {
                Map<String, InstrumentInput> results = new HashMap<>();
                while (rows.next()) {
                    String id = rows.getString("id");
                    results.put(id, new InstrumentInput(id, rows.getString("isin"), rows.getString("symbol"),
                        rows.getString("name"), InstrumentKind.valueOf(rows.getString("kind")), rows.getString("currency"),
                        rows.getString("sector"), rows.getString("country")));
                }
                return results;
            }
        } finally {
            idArray.free();
            isinArray.free();
            coinArray.free();
        }
    }

    private static void addFilter(StringBuilder conditions, List<Object> parameters, String sql, Object value) {
        if (value != null) {
            conditions.append(sql);
            parameters.add(value);
        }
    }

    private static void bindInsert(PreparedStatement statement, String portfolioId, Source source, UUID batchId, EntryInput row,
                                   Settlement original, UUID actionId)
        throws SQLException {
        statement.setObject(1, UUID.randomUUID());
        statement.setString(2, portfolioId);
        statement.setString(3, row.instrumentId());
        statement.setObject(4, row.date());
        statement.setObject(5, row.timestamp());
        statement.setString(6, row.type().name());
        statement.setBigDecimal(7, row.amount());
        statement.setBigDecimal(8, row.fee());
        statement.setBigDecimal(9, row.quantity());
        statement.setBigDecimal(10, row.unitPrice());
        statement.setString(11, row.currency());
        statement.setString(12, source.name());
        statement.setString(13, row.externalReference());
        statement.setString(14, row.note());
        statement.setObject(15, batchId);
        statement.setString(16, original == null ? null : original.currency());
        statement.setBigDecimal(17, original == null ? null : original.amount());
        statement.setBigDecimal(18, original == null ? null : original.fee());
        statement.setBigDecimal(19, original == null ? null : original.unitPrice());
        statement.setBigDecimal(20, original == null ? null : original.exchangeRate());
        statement.setObject(21, actionId);
        statement.setObject(22, original == null ? null : LedgerValidation.cashScale(row.currency()));
    }

    private static Portfolio portfolio(ResultSet row) throws SQLException {
        return new Portfolio(row.getString("id"), row.getString("name"), row.getString("base_currency"),
            row.getObject("created_at", OffsetDateTime.class));
    }

    private static Entry entry(ResultSet row) throws SQLException {
        String currency = row.getString("original_currency");
        var settlement = currency == null ? null : new Settlement(currency, row.getBigDecimal("original_amount"),
            row.getBigDecimal("original_fee"),row.getBigDecimal("original_unit_price"),row.getBigDecimal("exchange_rate"));
        return new Entry(row.getObject("id", UUID.class), row.getLong("sequence"), row.getString("portfolio_id"),
            row.getString("instrument_id"), row.getObject("booking_date", LocalDate.class),
            row.getObject("booked_at", OffsetDateTime.class), BookingType.valueOf(row.getString("type")),
            row.getBigDecimal("amount"), row.getBigDecimal("fee"), row.getBigDecimal("quantity"),
            row.getBigDecimal("unit_price"), row.getString("currency"), Source.valueOf(row.getString("source")),
            row.getString("external_reference"), row.getString("note"), row.getObject("import_batch_id", UUID.class),
            settlement, row.getObject("corporate_action_id",UUID.class));
    }
}
