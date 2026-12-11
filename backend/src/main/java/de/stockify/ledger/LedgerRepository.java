package de.stockify.ledger;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import javax.sql.DataSource;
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

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class LedgerRepository {
    private static final String ENTRY_COLUMNS = """
        id, sequence, portfolio_id, instrument_id, booking_date, booked_at, type, amount,
        fee, quantity, unit_price, currency, source, external_reference, note, import_batch_id
        """;
    private static final String INSERT_ENTRY = """
        INSERT INTO ledger_entry (id, portfolio_id, instrument_id, booking_date, booked_at, type, amount,
                                  fee, quantity, unit_price, currency, source, external_reference, note, import_batch_id)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
            throw new IllegalStateException("Ledger database operation failed", exception);
        }
    }

    List<Portfolio> portfolios(Connection connection, UUID ownerId) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT id, name, base_currency, created_at FROM portfolio WHERE owner_id = ? ORDER BY name, id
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
        String query = "SELECT id, name, base_currency, created_at FROM portfolio WHERE id = ?";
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
            INSERT INTO portfolio (id, name, base_currency, owner_id) VALUES (?, ?, ?, ?)
            ON CONFLICT (id) DO NOTHING RETURNING id, name, base_currency, created_at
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

    EntryPage entries(Connection connection, String portfolioId, EntryFilter filter) throws SQLException {
        StringBuilder conditions = new StringBuilder(" WHERE portfolio_id = ? AND voided_at IS NULL");
        List<Object> parameters = new ArrayList<>();
        parameters.add(portfolioId);
        addFilter(conditions, parameters, " AND booking_date >= ?", filter.from());
        addFilter(conditions, parameters, " AND booking_date <= ?", filter.to());
        addFilter(conditions, parameters, " AND type = ?", filter.type() == null ? null : filter.type().name());
        addFilter(conditions, parameters, " AND instrument_id = ?", filter.instrumentId());
        String sql = """
            WITH filtered AS (SELECT %s FROM ledger_entry %s)
            SELECT page.*, result.total
            FROM (SELECT count(*) AS total FROM filtered) result
            LEFT JOIN LATERAL (
                SELECT * FROM filtered ORDER BY booking_date, booked_at NULLS LAST, sequence LIMIT ? OFFSET ?
            ) page ON true
            ORDER BY page.booking_date, page.booked_at NULLS LAST, page.sequence
            """.formatted(ENTRY_COLUMNS, conditions);
        parameters.add(filter.limit());
        parameters.add(filter.offset());
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.size(); i++) {
                statement.setObject(i + 1, parameters.get(i));
            }
            try (var rows = statement.executeQuery()) {
                List<Entry> items = new ArrayList<>();
                long total = 0;
                while (rows.next()) {
                    total = rows.getLong("total");
                    if (rows.getObject("id") != null) {
                        items.add(entry(rows));
                    }
                }
                return new EntryPage(List.copyOf(items), total, filter.limit(), filter.offset());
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

    Entry insertManual(Connection connection, String portfolioId, EntryInput input) throws SQLException {
        try (var statement = connection.prepareStatement(INSERT_ENTRY + " RETURNING " + ENTRY_COLUMNS)) {
            bindInsert(statement, portfolioId, Source.MANUAL, null, input);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new IllegalStateException("Inserted manual transaction did not return a row");
                }
                return entry(rows);
            }
        }
    }

    void insertImported(Connection connection, String portfolioId, Source source, UUID batchId, List<EntryInput> inputs)
        throws SQLException {
        if (inputs.isEmpty()) {
            return;
        }
        try (var statement = connection.prepareStatement(INSERT_ENTRY)) {
            for (EntryInput input : inputs) {
                bindInsert(statement, portfolioId, source, batchId, input);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    boolean voidEntry(Connection connection, String portfolioId, UUID id) throws SQLException {
        try (var statement = connection.prepareStatement("""
            UPDATE ledger_entry SET voided_at = CURRENT_TIMESTAMP WHERE portfolio_id = ? AND id = ? AND voided_at IS NULL
            """)) {
            statement.setString(1, portfolioId);
            statement.setObject(2, id);
            return statement.executeUpdate() == 1;
        }
    }

    record BrokerKey(String id,String name) {}

    Map<BrokerKey,String> brokerAliases(Connection c,Source source,Collection<String> ids) throws SQLException {
        var result=new HashMap<BrokerKey,String>();
        if (ids.isEmpty()) return result;
        var array=c.createArrayOf("varchar",ids.toArray());
        try(var s=c.prepareStatement("SELECT broker_id,broker_name,instrument_id FROM broker_instrument_alias WHERE source=? AND broker_id=ANY(?)")) {
            s.setString(1,source.name());
            s.setArray(2,array);
            try(var r=s.executeQuery()) {
                while(r.next()) result.put(new BrokerKey(r.getString(1),r.getString(2)),r.getString(3));
            }
        } finally { array.free(); }
        return result;
    }

    Map<String, InstrumentInput> instruments(Connection connection, Collection<String> ids, Collection<String> isins)
        throws SQLException {
        if (ids.isEmpty() && isins.isEmpty()) {
            return Map.of();
        }
        var idArray = connection.createArrayOf("varchar", ids.toArray());
        var isinArray = connection.createArrayOf("varchar", isins.toArray());
        try (var statement = connection.prepareStatement("""
            SELECT id, isin, symbol, name, kind, currency, sector, country FROM instrument
            WHERE id = ANY (?) OR isin = ANY (?)
            """)) {
            statement.setArray(1, idArray);
            statement.setArray(2, isinArray);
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
        }
    }

    void insertBatch(Connection connection, UUID id, String portfolioId, Source source, String filename, ImportResult result)
        throws SQLException {
        try (var statement = connection.prepareStatement("""
            INSERT INTO import_batch (id, portfolio_id, source, filename, inserted_count, duplicate_count, conflict_count)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """)) {
            statement.setObject(1, id);
            statement.setString(2, portfolioId);
            statement.setString(3, source.name());
            statement.setString(4, filename);
            statement.setInt(5, result.added());
            statement.setInt(6, result.duplicates());
            statement.setInt(7, result.conflicts());
            statement.executeUpdate();
        }
    }

    List<ImportBatch> batches(Connection connection, String portfolioId, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT id, portfolio_id, source, filename, received_at, inserted_count, duplicate_count, conflict_count
            FROM import_batch WHERE portfolio_id = ? ORDER BY received_at DESC, id LIMIT ? OFFSET ?
            """)) {
            statement.setString(1, portfolioId);
            statement.setInt(2, limit);
            statement.setInt(3, offset);
            try (var rows = statement.executeQuery()) {
                List<ImportBatch> result = new ArrayList<>();
                while (rows.next()) {
                    result.add(new ImportBatch(rows.getObject("id", UUID.class), rows.getString("portfolio_id"),
                        Source.valueOf(rows.getString("source")), rows.getString("filename"),
                        rows.getObject("received_at", OffsetDateTime.class), rows.getInt("inserted_count"),
                        rows.getInt("duplicate_count"), rows.getInt("conflict_count")));
                }
                return List.copyOf(result);
            }
        }
    }

    private static void addFilter(StringBuilder conditions, List<Object> parameters, String sql, Object value) {
        if (value != null) {
            conditions.append(sql);
            parameters.add(value);
        }
    }

    private static void bindInsert(PreparedStatement statement, String portfolioId, Source source, UUID batchId, EntryInput row)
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
    }

    private static Portfolio portfolio(ResultSet row) throws SQLException {
        return new Portfolio(row.getString("id"), row.getString("name"), row.getString("base_currency"),
            row.getObject("created_at", OffsetDateTime.class));
    }

    private static Entry entry(ResultSet row) throws SQLException {
        return new Entry(row.getObject("id", UUID.class), row.getLong("sequence"), row.getString("portfolio_id"),
            row.getString("instrument_id"), row.getObject("booking_date", LocalDate.class),
            row.getObject("booked_at", OffsetDateTime.class), BookingType.valueOf(row.getString("type")),
            row.getBigDecimal("amount"), row.getBigDecimal("fee"), row.getBigDecimal("quantity"),
            row.getBigDecimal("unit_price"), row.getString("currency"), Source.valueOf(row.getString("source")),
            row.getString("external_reference"), row.getString("note"), row.getObject("import_batch_id", UUID.class));
    }
}
