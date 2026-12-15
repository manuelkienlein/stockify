package de.stockify.exchange;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.transaction.Transactional;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.postgresql.PGConnection;

@ApplicationScoped
public class CatalogExchange {
    public static final long MAX_UPLOAD_BYTES = ExchangeFiles.FILE_LIMIT;
    public record DatasetSummary(CatalogExchangeData dataset, int added, int updated, int skipped) {}

    private final DataSource db;
    private final TransactionSynchronizationRegistry transaction;

    @Inject
    public CatalogExchange(DataSource db, TransactionSynchronizationRegistry transaction) {
        this.db = db;
        this.transaction = transaction;
    }

    @Transactional
    @TransactionConfiguration(timeout = 1800)
    public void export(List<String> ids, ExportPlan plan, boolean csv, Path path) {
        try (var c = db.getConnection(); var st = c.createStatement()) {
            st.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ");
            selection(st);
            if (ids.isEmpty()) st.executeUpdate("INSERT INTO exchange_selection SELECT id FROM instrument");
            else {
                var wanted = new HashSet<String>();
                for (String id : ids) wanted.add(MarketValidation.instrumentId(id));
                try (var ps = c.prepareStatement("INSERT INTO exchange_selection SELECT id FROM instrument WHERE id=ANY(?)")) {
                    ps.setArray(1, c.createArrayOf("varchar", wanted.toArray()));
                    if (ps.executeUpdate() != wanted.size()) throw ApiProblem.badRequest("Ein ausgewähltes Instrument fehlt im Katalog.");
                }
            }
            plan.select(st, !ids.isEmpty());
            CatalogFiles.write(c.unwrap(PGConnection.class).getCopyAPI(), plan.files(), csv, path);
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("Katalogexport fehlgeschlagen", e);
        }
    }

    private static void selection(Statement st) throws SQLException {
        st.execute("SET LOCAL TIME ZONE 'UTC'");
        st.execute("SET LOCAL DateStyle TO 'ISO, YMD'");
        st.execute("CREATE TEMP TABLE exchange_scope(kind text,ref bigint,PRIMARY KEY(kind,ref)) ON COMMIT DROP");
        st.execute("CREATE TEMP TABLE exchange_selection (id varchar(96) PRIMARY KEY) ON COMMIT DROP");
    }

    private static void createStage(Statement st, CatalogExchangeData part) throws SQLException {
        st.execute("CREATE TEMP TABLE " + part.table + " ON COMMIT DROP AS " + part.query + " WITH NO DATA");
        var changes = new StringJoiner(",");
        try (var rows = st.executeQuery("SELECT * FROM " + part.table + " LIMIT 0")) {
            var meta = rows.getMetaData();
            if (meta.getColumnCount() != part.columns.size()) throw new IllegalStateException(part.filename);
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String column = part.columns.get(i - 1);
                if (!column.equals(meta.getColumnLabel(i)))
                    throw new IllegalStateException("CSV column does not match query: " + column);
                if (meta.getColumnType(i) != Types.NUMERIC) continue;
                // COPY normally rounds to the destination scale before running CHECKs.
                // Stage unbounded numerics to reject precision loss and non-finite values.
                int scale = column.equals("expense_ratio_pct") ? 5 : 18;
                changes.add("ALTER COLUMN " + column + " TYPE numeric");
                changes.add("ADD CHECK (abs(" + column + ")<1e20 AND min_scale(" + column + ")<=" + scale + ")");
            }
        }
        if (changes.length() != 0) st.execute("ALTER TABLE " + part.table + " " + changes);
    }

    @Transactional
    @TransactionConfiguration(timeout = 1800)
    public List<DatasetSummary> load(Path path, boolean csv, UUID actor, boolean preview) {
        return load(path, csv, actor, preview, false);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public long loadMarketData(Path path) {
        return load(path, false, null, false, true).stream().mapToLong(row -> (long) row.added() + row.updated()).sum();
    }

    private List<DatasetSummary> load(Path path, boolean csv, UUID actor, boolean preview, boolean remote) {
        try (var c = db.getConnection(); var st = c.createStatement()) {
            st.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ");
            selection(st);
            var copy = c.unwrap(PGConnection.class).getCopyAPI();
            var staged = EnumSet.noneOf(CatalogExchangeData.class);
            var parts = CatalogFiles.read((part,sql,input) -> {
                if (staged.add(part)) createStage(st,part);
                return copy.copyIn(sql,input);
            }, path, csv);
            if (remote) checkMarketData(st, parts);
            var result = CatalogExchangeMerge.apply(st, parts, actor, remote);
            if (preview) transaction.setRollbackOnly();
            return result;
        } catch (IOException e) {
            throw ApiProblem.badRequest("Die Datei konnte nicht vollständig gelesen werden. Bitte Format und ZIP prüfen.");
        } catch (SQLException e) {
            String state = Objects.toString(e.getSQLState(), "");
            if (state.equals("40001") || state.equals("40P01"))
                throw ApiProblem.conflict("Daten wurden gleichzeitig geändert. Bitte erneut prüfen.");
            if (state.startsWith("22") || state.startsWith("23") || state.equals("P0001") || state.equals("21000"))
                throw ApiProblem.badRequest("Ungültige oder widersprüchliche Katalogdaten. Der Import wurde zurückgerollt.");
            throw new IllegalStateException("Katalogimport fehlgeschlagen", e);
        }
    }

    // This unattended path accepts only the datasets and provider revisions
    // emitted by the service. Manual files retain their separate preview flow.
    private static void checkMarketData(Statement st, Set<CatalogExchangeData> parts) throws SQLException {
        var required = EnumSet.of(CatalogExchangeData.CURRENCIES, CatalogExchangeData.INSTRUMENTS,
                CatalogExchangeData.PRICES, CatalogExchangeData.FX_RATES, CatalogExchangeData.REPORTS);
        var allowed = EnumSet.copyOf(required);
        allowed.add(CatalogExchangeData.ORGANIZATIONS);
        allowed.add(CatalogExchangeData.EXCHANGES);
        allowed.add(CatalogExchangeData.SPLITS);
        if (!parts.containsAll(required) || !allowed.containsAll(parts)) {
            throw ApiProblem.badRequest("Unerwartete Tabellen im Market-Data-Archiv.");
        }
        if (parts.contains(CatalogExchangeData.SPLITS)) {
            CatalogExchangeMerge.reject(st, """
                    SELECT 1 FROM exchange_splits WHERE source IS NULL OR source NOT IN ('EODHD','MANUAL') OR isin IS NULL
                    """, "Ungültige Splitquelle oder fehlende ISIN im Market-Data-Archiv.");
        }
        st.executeUpdate("DELETE FROM exchange_prices WHERE source='MANUAL'");
        st.executeUpdate("DELETE FROM exchange_fx_rates WHERE source='MANUAL'");
        st.executeUpdate("DELETE FROM exchange_reports WHERE source='MANUAL'");
        CatalogExchangeMerge.reject(st, """
                SELECT 1 FROM exchange_prices WHERE source_updated_at IS NULL OR source IS NULL
                UNION ALL SELECT 1 FROM exchange_fx_rates WHERE source_updated_at IS NULL OR source IS DISTINCT FROM 'ECB'
                UNION ALL SELECT 1 FROM exchange_reports WHERE source IS NULL OR source !~ '^(SEC[.][0-9]{10}|EODHD[.][A-Z0-9._-]+)$'
                """, "Unvollständige Anbieterzuordnung im Market-Data-Archiv.");
    }
}
