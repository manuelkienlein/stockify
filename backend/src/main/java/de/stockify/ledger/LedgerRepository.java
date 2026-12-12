package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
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
        fee, quantity, unit_price, currency_code(currency_id) AS currency, source, external_reference, note, import_batch_id,
        corporate_action_id, currency_code(original_currency_id) AS original_currency, original_amount,
        original_fee, original_unit_price, eur_per_unit
        """;
    private static final String INSERT_ENTRY = """
        INSERT INTO ledger_entry (id, portfolio_id, instrument_id, booking_date, booked_at, type, amount,
                                  fee, quantity, unit_price, currency_id, source, external_reference, note, import_batch_id,
                                  original_currency_id,original_amount,original_fee,original_unit_price,eur_per_unit,corporate_action_id)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, resolve_currency(?), ?, ?, ?, ?, resolve_currency(?), ?, ?, ?, ?, ?)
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
                SELECT * FROM filtered ORDER BY booking_date, corporate_action_id IS NULL, booked_at NULLS LAST, sequence LIMIT ? OFFSET ?
            ) page ON true
            ORDER BY page.booking_date, page.corporate_action_id IS NULL, page.booked_at NULLS LAST, page.sequence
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

    record BrokerKey(String id,String name) {}

    Map<BrokerKey,String> brokerAliases(Connection c,Source source,Collection<String> ids) throws SQLException {
        var result=new HashMap<BrokerKey,String>();
        if (ids.isEmpty()) return result;
        var array=c.createArrayOf("varchar",ids.toArray());
        try(var s=c.prepareStatement("SELECT broker_id,broker_name,instrument_id FROM instrument_broker_alias WHERE source=? AND broker_id=ANY(?)")) {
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
            SELECT id, isin, symbol, name, kind, currency_code(currency_id) AS currency, (SELECT name FROM sector WHERE id=instrument.sector_id) sector,
                   (SELECT name FROM country WHERE id=instrument.country_id) country FROM instrument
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

    UUID createBatch(Connection c, String portfolio, Source source, String filename, byte[] original) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var stmt = c.prepareStatement("""
                INSERT INTO import_batch(id,portfolio_id,source,filename,original_csv,status,inserted_count,duplicate_count,conflict_count)
                VALUES (?,?,?,?,?,'UPLOADED',0,0,0)
                """)) {
            stmt.setObject(1,id);
            stmt.setString(2,portfolio);
            stmt.setString(3,source.name());
            stmt.setString(4,filename);
            stmt.setBytes(5,original);
            stmt.executeUpdate();
        }
        return id;
    }

    void finishBatch(Connection c, String portfolio, UUID id, Source source, ImportResult result) throws SQLException {
        try (var stmt = c.prepareStatement("""
                UPDATE import_batch SET source=?, status=?, inserted_count=inserted_count+?,
                    duplicate_count=duplicate_count+?, conflict_count=conflict_count+?,
                    pending_payload=CASE WHEN ? THEN pending_payload ELSE NULL END WHERE portfolio_id=? AND id=?
                """)) {
            stmt.setString(1,source.name());
            stmt.setString(2,result.pending()>0 ? "PENDING" : "COMPLETED");
            stmt.setInt(3,result.added());
            stmt.setInt(4,result.duplicates());
            stmt.setInt(5,result.conflicts());
            stmt.setBoolean(6,result.pending()>0);
            stmt.setString(7,portfolio);
            stmt.setObject(8,id);
            stmt.executeUpdate();
        }
    }

    void claimUpload(Connection c, String portfolio, UUID id, String filename) throws SQLException {
        try (var stmt = c.prepareStatement("""
                SELECT id FROM import_batch WHERE portfolio_id=? AND id=? AND filename=? AND status='UPLOADED' FOR UPDATE
                """)) {
            stmt.setString(1,portfolio);
            stmt.setObject(2,id);
            stmt.setString(3,filename);
            try (var row=stmt.executeQuery()) {
                if (!row.next()) throw de.stockify.shared.ApiProblem.conflict("Upload unbekannt oder bereits verarbeitet.");
            }
        }
    }

    List<ImportBatch> batches(Connection connection, String portfolioId, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT id, portfolio_id, source, filename, received_at, inserted_count, duplicate_count, conflict_count, status, original_csv IS NOT NULL AS has_original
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
                        rows.getInt("duplicate_count"), rows.getInt("conflict_count"), rows.getString("status"), rows.getBoolean("has_original")));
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
        statement.setBigDecimal(20, original == null ? null : original.eurPerUnit());
        statement.setObject(21, actionId);
    }

    private static Portfolio portfolio(ResultSet row) throws SQLException {
        return new Portfolio(row.getString("id"), row.getString("name"), row.getString("base_currency"),
            row.getObject("created_at", OffsetDateTime.class));
    }

    private static Entry entry(ResultSet row) throws SQLException {
        String currency = row.getString("original_currency");
        var settlement = currency == null ? null : new Settlement(currency, row.getBigDecimal("original_amount"),
            row.getBigDecimal("original_fee"),row.getBigDecimal("original_unit_price"),row.getBigDecimal("eur_per_unit"));
        return new Entry(row.getObject("id", UUID.class), row.getLong("sequence"), row.getString("portfolio_id"),
            row.getString("instrument_id"), row.getObject("booking_date", LocalDate.class),
            row.getObject("booked_at", OffsetDateTime.class), BookingType.valueOf(row.getString("type")),
            row.getBigDecimal("amount"), row.getBigDecimal("fee"), row.getBigDecimal("quantity"),
            row.getBigDecimal("unit_price"), row.getString("currency"), Source.valueOf(row.getString("source")),
            row.getString("external_reference"), row.getString("note"), row.getObject("import_batch_id", UUID.class),
            settlement, row.getObject("corporate_action_id",UUID.class));
    }
}
