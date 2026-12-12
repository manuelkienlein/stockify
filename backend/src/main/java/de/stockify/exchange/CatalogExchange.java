package de.stockify.exchange;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.zip.*;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;

import static de.stockify.exchange.CatalogExchangeData.*;

@ApplicationScoped
public class CatalogExchange {
    static final int FILE_LIMIT = 512 * 1024 * 1024;
    static final long EXPANDED_LIMIT = 4L * 1024 * 1024 * 1024;
    static final int PRICE_PART_SIZE = 64 * 1024 * 1024;
    private final DataSource db;

    @Inject
    public CatalogExchange(DataSource db) {
        this.db = db;
    }

    public record Counts(int added, int existing) {}
    public record Result(Counts instruments, Counts prices, Counts reports, Counts valuations) {}

    @Transactional
    @TransactionConfiguration(timeout = 1800)
    public void export(List<String> ids, Set<CatalogExchangeData> parts, Path path) {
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
            var copy = c.unwrap(PGConnection.class).getCopyAPI();
            try (var raw = new BufferedOutputStream(Files.newOutputStream(path));
                 var archive = new ZipOutputStream(bounded(raw, FILE_LIMIT))) {
                var expanded = bounded(archive, EXPANDED_LIMIT);
                for (var part : parts) write(copy, part, archive, expanded);
            }
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("Katalogexport fehlgeschlagen", e);
        }
    }

    private static void write(CopyManager copy, CatalogExchangeData part, ZipOutputStream zip, OutputStream output) throws SQLException, IOException {
        var header = (String.join(",", part.columns) + "\n").getBytes(StandardCharsets.UTF_8);
        zip.putNextEntry(new ZipEntry(part.entry));
        output.write(header);
        if (part != PRICES) {
            copy.copyOut("COPY (" + part.query + ") TO STDOUT WITH (FORMAT CSV, ENCODING 'UTF8')", output);
        } else {
            // PostgreSQL sends each complete CSV record in one COPY OUT data message.
            var operation = copy.copyOut("COPY (" + part.query + ") TO STDOUT WITH (FORMAT CSV, ENCODING 'UTF8')");
            try {
                writePriceRows(operation::readFromCopy, zip, output, header, PRICE_PART_SIZE);
            } finally {
                if (operation.isActive()) operation.cancelCopy();
            }
        }
        zip.closeEntry();
    }

    @FunctionalInterface
    interface PriceRows { byte[] next() throws SQLException; }

    static void writePriceRows(PriceRows rows, ZipOutputStream zip, OutputStream output, byte[] header, int partSize)
            throws SQLException, IOException {
        long size = header.length;
        int index = 1;
        for (byte[] row; (row = rows.next()) != null;) {
            if (size + row.length > partSize && size > header.length) {
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry(String.format(Locale.ROOT, "stockify-v1/prices-%04d.csv", ++index)));
                output.write(header);
                size = header.length;
            }
            output.write(row);
            size += row.length;
        }
    }

    static OutputStream bounded(OutputStream out, long max) {
        return new OutputStream() {
            long length;
            private void reserve(int n) {
                length += n;
                if (length > max) throw ApiProblem.badRequest("Dateigröße überschritten. Bitte den Katalog in kleineren Auszügen übertragen.");
            }
            public void write(int b) throws IOException { reserve(1); out.write(b); }
            public void write(byte[] b, int off, int len) throws IOException { reserve(len); out.write(b, off, len); }
        };
    }

    private static void selection(Statement st) throws SQLException {
        st.execute("CREATE TEMP TABLE exchange_selection (id varchar(96) PRIMARY KEY) ON COMMIT DROP");
    }

    @Transactional
    @TransactionConfiguration(timeout = 1800)
    public Result load(Path path) {
        try (var c = db.getConnection(); var st = c.createStatement()) {
            selection(st);
            for (var part : CatalogExchangeData.values())
                st.execute("CREATE TEMP TABLE " + part.table + " ON COMMIT DROP AS " + part.query + " WITH NO DATA");
            var copy = c.unwrap(PGConnection.class).getCopyAPI();
            boolean hasCatalog = readArchive(path, copy);
            st.execute("LOCK TABLE instrument IN SHARE ROW EXCLUSIVE MODE");
            return CatalogExchangeMerge.apply(st, hasCatalog);
        } catch (IOException e) {
            throw ApiProblem.badRequest("Die Datei konnte nicht vollständig gelesen werden.");
        } catch (SQLException e) {
            String state = Objects.toString(e.getSQLState(), "");
            if (state.startsWith("22") || state.startsWith("23") || state.equals("P0001") || state.equals("21000"))
                throw ApiProblem.badRequest("Ungültige oder widersprüchliche Katalogdaten. Der Import wurde zurückgerollt.");
            throw new IllegalStateException("Katalogimport fehlgeschlagen", e);
        }
    }

    private static boolean readArchive(Path path, CopyManager copy) throws IOException, SQLException {
        var seen = new HashSet<String>();
        var budget = new Budget(EXPANDED_LIMIT);
        try (var zip = new ZipFile(path.toFile())) {
            if (zip.size() > 1024) throw ApiProblem.badRequest("Zu viele ZIP-Einträge.");
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() && name.equals("stockify-v1/")) continue;
                String filename = name.startsWith("stockify-v1/") ? name.substring("stockify-v1/".length()) : name;
                // Finder stores resource forks in this reserved directory or beside the original file.
                if (name.startsWith("__MACOSX/") || filename.equals(".DS_Store")
                        || (filename.startsWith("._") && !filename.contains("/"))) continue;
                var part = CatalogExchangeData.forFile(filename);
                if (!seen.add(filename)) throw ApiProblem.badRequest("Doppelter ZIP-Eintrag: " + name);
                if (entry.getSize() > budget.left) throw ApiProblem.badRequest("Das ZIP ist entpackt zu groß.");
                try (var input = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
                    read(copy, part, input, budget);
                    if (input.getChecksum().getValue() != entry.getCrc()) throw ApiProblem.badRequest("Beschädigter ZIP-Eintrag: " + name);
                }
            }
        }
        if (seen.isEmpty()) throw ApiProblem.badRequest("Das ZIP enthält keine Katalog-, Kurs- oder Berichtsdaten.");
        return seen.contains("catalog.csv");
    }

    static class Budget {
        long left;
        Budget(long limit) { left = limit; }
        void take(int n) {
            if (n > 0 && (left -= n) < 0) throw ApiProblem.badRequest("Die Importdaten überschreiten die zulässige Größe.");
        }
    }

    private static void read(CopyManager copy, CatalogExchangeData part, InputStream input, Budget budget) throws IOException, SQLException {
        var head = new ByteArrayOutputStream();
        int b;
        while ((b = input.read()) != -1 && b != '\n') {
            if (head.size() >= 4096) throw ApiProblem.badRequest("Ungültige CSV-Kopfzeile.");
            head.write(b);
        }
        budget.take(head.size() + 1);
        String header = head.toString(StandardCharsets.UTF_8).stripTrailing();
        char delimiter = header.contains(";") ? ';' : ',';
        String columns = part.importColumns(header, delimiter);
        var limited = new FilterInputStream(input) {
            public int read(byte[] buf, int off, int len) throws IOException {
                int n = super.read(buf, off, len);
                budget.take(n);
                return n;
            }
            public int read() throws IOException {
                int value = super.read();
                if (value >= 0) budget.take(1);
                return value;
            }
        };
        try {
            copy.copyIn("COPY " + part.table + "(" + columns + ") FROM STDIN WITH (FORMAT CSV, DELIMITER '" + delimiter
                    + "', FORCE_NULL (" + columns + "), ENCODING 'UTF8')", limited);
        } catch (SQLException e) {
            if (e.getSQLState() != null && e.getSQLState().startsWith("22"))
                throw ApiProblem.badRequest("Ungültiges CSV-Format oder ungültiger Feldwert in " + part.entry + ".");
            throw e;
        }
    }
}
