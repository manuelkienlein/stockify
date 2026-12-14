package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import jakarta.ws.rs.core.Response;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Shared limits apply to the entire transfer, including headers and every part. */
final class ExchangeFiles {
    static final int FILE_LIMIT = 512 * 1024 * 1024;
    static final long EXPANDED_LIMIT = 4L * 1024 * 1024 * 1024;
    static final int ENTRY_LIMIT = 1024;

    private ExchangeFiles() {}

    @FunctionalInterface
    interface FileOperation<T> {
        T run(Path file) throws IOException;
    }

    static <T> T upload(InputStream input, FileOperation<T> operation) throws IOException {
        if (input == null) throw ApiProblem.badRequest("Datei fehlt.");
        var path = Files.createTempFile("stockify-import-", ".tmp");
        try {
            try (var out = new BufferedOutputStream(Files.newOutputStream(path))) {
                input.transferTo(bounded(out, FILE_LIMIT));
            }
            return operation.run(path);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @FunctionalInterface
    interface Export {
        void write(Path file) throws IOException;
    }

    static Response download(String name, Export exporter) throws IOException {
        var path = Files.createTempFile("stockify-export-", ".tmp");
        try {
            exporter.write(path);
            long size = Files.size(path);
            return Response.ok(Files.newInputStream(path, StandardOpenOption.READ, StandardOpenOption.DELETE_ON_CLOSE))
                    .type(name.endsWith(".csv") ? "text/csv;charset=UTF-8" : "application/zip")
                    .header("Content-Length", size)
                    .header("Content-Disposition", "attachment; filename=" + name).build();
        } catch (RuntimeException | IOException e) {
            Files.deleteIfExists(path);
            throw e;
        }
    }

    static OutputStream bounded(OutputStream out, long max) {
        return new FilterOutputStream(out) {
            long left = max;
            private void reserve(int n) {
                if ((left -= n) < 0) throw ApiProblem.badRequest("Dateigröße überschritten. Bitte kleinere Auszüge übertragen.");
            }
            public void write(int b) throws IOException { reserve(1); out.write(b); }
            public void write(byte[] b, int off, int len) throws IOException { reserve(len); out.write(b, off, len); }
        };
    }

    static final class Budget {
        private long left;
        Budget(long limit) { left = limit; }

        void take(int n) {
            if (n > 0 && (left -= n) < 0) throw ApiProblem.badRequest("Die Importdaten überschreiten die zulässige Größe.");
        }

        InputStream limit(InputStream input) {
            return new FilterInputStream(input) {
                public int read(byte[] buf, int off, int len) throws IOException {
                    int n = super.read(buf, off, len);
                    take(n);
                    return n;
                }
                public int read() throws IOException {
                    int value = super.read();
                    if (value >= 0) take(1);
                    return value;
                }
            };
        }

        CheckedInputStream open(ZipFile zip, ZipEntry entry) throws IOException {
            if (entry.getSize() > left) throw ApiProblem.badRequest("Das ZIP ist entpackt zu groß.");
            return new CheckedInputStream(limit(zip.getInputStream(entry)), new CRC32());
        }
    }

    static void verify(ZipEntry entry, CheckedInputStream input) throws IOException {
        if (input.read() != -1 || input.getChecksum().getValue() != entry.getCrc())
            throw ApiProblem.badRequest("Beschädigter ZIP-Eintrag: " + entry.getName());
    }
}
