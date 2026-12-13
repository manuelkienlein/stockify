package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import java.util.zip.*;
import org.postgresql.copy.CopyManager;
import org.postgresql.util.PSQLException;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.exchange.ExchangeFiles.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class CatalogFiles {
    private static final int PRICE_FILE_LIMIT = 256 * 1024 * 1024;

    private CatalogFiles() {}

    static void templates(Path path) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var part : values()) {
                zip.putNextEntry(new ZipEntry(DIRECTORY + part.filename));
                zip.write(header(part));
                zip.closeEntry();
            }
        }
    }

    private static byte[] header(CatalogExchangeData part) {
        return (String.join(",", part.columns) + "\n").getBytes(UTF_8);
    }

    static void write(CopyManager copy, Set<CatalogExchangeData> parts, boolean csv, Path path)
            throws SQLException, IOException {
        try (var file = bounded(new BufferedOutputStream(Files.newOutputStream(path)), FILE_LIMIT)) {
            if (csv) {
                writePart(copy, parts.iterator().next(), null, file);
                return;
            }
            try (var zip = new ZipOutputStream(file)) {
                var expanded = bounded(zip, EXPANDED_LIMIT);
                for (var part : parts) {
                    zip.putNextEntry(new ZipEntry(DIRECTORY + part.filename));
                    writePart(copy, part, zip, expanded);
                    zip.closeEntry();
                }
            }
        }
    }

    private static void writePart(CopyManager copy, CatalogExchangeData part, ZipOutputStream zip,
                                  OutputStream output) throws SQLException, IOException {
        var header = header(part);
        output.write(header);
        // Use the very same projection for the header and the COPY stream.
        String sql = "COPY (SELECT " + String.join(",", part.columns) + " FROM (" + part.query
                + ") exported) TO STDOUT WITH (FORMAT CSV, ENCODING 'UTF8')";
        if (part != PRICES || zip == null) {
            copy.copyOut(sql, output);
            return;
        }
        // PostgreSQL sends each complete CSV record in one COPY OUT message, even with embedded newlines.
        var operation = copy.copyOut(sql);
        try {
            writePriceRows(operation::readFromCopy, zip, output, header);
        } finally {
            if (operation.isActive()) operation.cancelCopy();
        }
    }

    @FunctionalInterface
    interface PriceRows { byte[] next() throws SQLException; }

    static void writePriceRows(PriceRows rows, ZipOutputStream zip, OutputStream output, byte[] header)
            throws SQLException, IOException {
        long size = header.length;
        int index = 1;
        for (byte[] row; (row = rows.next()) != null;) {
            if (size + row.length > PRICE_FILE_LIMIT) {
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry(DIRECTORY + String.format(Locale.ROOT, "prices-%04d.csv", ++index)));
                output.write(header);
                size = header.length;
            }
            output.write(row);
            size += row.length;
        }
    }

    @FunctionalInterface
    interface CsvSink {
        long copyIn(CatalogExchangeData part, String sql, InputStream input) throws IOException, SQLException;
    }

    static Set<CatalogExchangeData> read(CsvSink copy, Path path, boolean csv) throws IOException, SQLException {
        if (csv) {
            try (var input = Files.newInputStream(path)) {
                return EnumSet.of(readCsv(copy, null, input));
            }
        }
        var seen = new HashSet<String>();
        var parts = EnumSet.noneOf(CatalogExchangeData.class);
        var budget = new Budget(EXPANDED_LIMIT);
        try (var zip = new ZipFile(path.toFile())) {
            if (zip.size() > ENTRY_LIMIT) throw ApiProblem.badRequest("Zu viele ZIP-Einträge.");
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                var entry = entries.nextElement();
                String filename = filename(entry.getName());
                if (filename == null) continue;
                if (!seen.add(filename)) throw ApiProblem.badRequest("Doppelter ZIP-Eintrag: " + filename);
                try (var input = budget.open(zip, entry)) {
                    parts.add(readCsv(copy, filename, input));
                    verify(entry, input);
                }
            }
        }
        if (parts.isEmpty()) throw ApiProblem.badRequest("Das ZIP enthält keine Marktdaten.");
        return parts;
    }

    static String filename(String name) {
        if (name.startsWith("__MACOSX/")) return null;
        var file = name.startsWith(DIRECTORY) ? name.substring(DIRECTORY.length()) : name;
        if (file.isEmpty() || file.equals(".DS_Store") || (file.startsWith("._") && !file.contains("/"))) return null;
        forFile(file);
        return file;
    }

    private static CatalogExchangeData readCsv(CsvSink copy, String filename, InputStream input)
            throws IOException, SQLException {
        var head = new ByteArrayOutputStream();
        int b;
        while ((b = input.read()) != -1 && b != '\n') {
            if (head.size() >= 4096) throw ApiProblem.badRequest("Ungültige CSV-Kopfzeile.");
            head.write(b);
        }
        String header = head.toString(UTF_8).stripTrailing();
        char delimiter = header.contains(";") ? ';' : ',';
        var fields = fields(header, delimiter);
        var part = filename == null ? detect(fields) : forFile(filename);
        String columns = part.importColumns(fields);
        try {
            copy.copyIn(part, "COPY " + part.table + "(" + columns + ") FROM STDIN WITH (FORMAT CSV, DELIMITER '" + delimiter
                    + "', FORCE_NULL (" + columns + "), ENCODING 'UTF8')", input);
        } catch (PSQLException e) {
            boolean precision = "23514".equals(e.getSQLState());
            if (!precision && (e.getSQLState() == null || !e.getSQLState().startsWith("22"))) throw e;
            String detail = e.getServerErrorMessage() == null ? null : e.getServerErrorMessage().getWhere();
            // The original driver message can contain the entire row, including private fields.
            var line = java.util.regex.Pattern.compile("(?:line|Zeile) (\\d+)").matcher(Objects.toString(detail, ""));
            String location = line.find() ? ", Zeile " + (Long.parseLong(line.group(1)) + 1) : "";
            String reason = precision ? "Ungültige Zahl oder zu viele Dezimalstellen in " : "Ungültiges CSV-Format oder Feld in ";
            throw ApiProblem.badRequest(reason + Objects.requireNonNullElse(filename, part.filename) + location + ".");
        }
        return part;
    }
}
