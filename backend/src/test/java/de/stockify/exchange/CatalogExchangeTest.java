package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.stockify.exchange.CatalogExchangeData.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CatalogExchangeTest {
    @Test void catalogAcceptsBomAndReorderedRequiredColumns() {
        assertEquals("name,id,currency,kind,symbol", CATALOG.importColumns(fields("\uFEFFname;id;currency;kind;symbol", ';')));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns(fields("id,name,symbol,currency", ',')));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns(fields("id,name,symbol,currency,kind,id", ',')));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns(fields("id,name,symbol,currency,kind,password_hash", ',')));
    }

    @Test void canonicalFilesHaveDistinctCompleteHeaders() {
        for (var part : CatalogExchangeData.values()) {
            String header = String.join(",", part.columns);
            assertEquals(header, part.importColumns(fields(header, ',')));
        }
        assertThrows(ApiProblem.class, () -> PRICES.importColumns(fields("instrument_id,close_price", ',')));
    }

    @Test void priceSchemaIncludesBothIdentifiersAndSupportsPartialImports() {
        assertTrue(PRICES.columns.containsAll(List.of("instrument_id", "isin")));
        assertEquals("instrument_id,isin,currency,source,quote_date,close_price",
                PRICES.importColumns(fields("instrument_id,isin,currency,source,quote_date,close_price", ',')));
    }

    @Test void catalogAcceptsSeparateNamesForUncodedReferences() {
        var withNames = "id,name,kind,symbol,currency,sector_name,industry_name,country_name,issuer_country_name";
        assertEquals(withNames, CATALOG.importColumns(fields(withNames, ',')));
    }

    @Test void oldReportsCanOmitPortableIssuerId() {
        String legacy = String.join(",",REPORTS.columns).replace(",issuer_uid","");
        assertEquals(legacy,REPORTS.importColumns(fields(legacy,',')));
        assertTrue(CATALOG.columns.contains("issuer_uid"));
        assertTrue(REPORTS.columns.contains("issuer_uid"));
        assertThrows(ApiProblem.class, () -> REPORTS.importColumns(fields(legacy.replace(",source",""),',')));
    }

    @Test void standaloneFilesDetectedByColumnsAndValidatedAgainstFixedSchema() {
        for (var part : values()) assertEquals(part, detect(part.columns));
        for (var key : List.of("isin", "instrument_id")) {
            var header = fields("\uFEFF\"" + key + "\";CURRENCY;SOURCE;quote_date;close_price", ';');
            assertEquals(PRICES, detect(header));
            assertEquals(key + ",currency,source,quote_date,close_price", PRICES.importColumns(header));
        }
        assertThrows(ApiProblem.class, () -> PRICES.importColumns(fields("currency,source,quote_date,close_price", ',')));
        assertThrows(ApiProblem.class, () -> detect(fields("datetime,date,account_type,category,type,symbol", ',')));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns(fields("id,name,kind,symbol,currency,id) FROM STDIN--", ',')));
    }

    @Test void acceptsFinderMetadataButNoNestedPathsOrUnexpectedData() {
        assertNull(CatalogFiles.filename("__MACOSX/._stockify-data"));
        assertNull(CatalogFiles.filename(DIRECTORY + ".DS_Store"));
        assertEquals("catalog.csv", CatalogFiles.filename(DIRECTORY + "catalog.csv"));
        for (String name : List.of("../prices.csv", "stockify-data/nested/catalog.csv", "user.csv", "a/prices.csv", "prices-foo.csv"))
            assertThrows(ApiProblem.class, () -> CatalogFiles.filename(name));
    }

    @Test void exportSelectionDefaultsToAllPartsAndRequiresInstrumentScope() {
        var standard = new CatalogExchangeResource.Selection(List.of(), null);
        assertEquals(values().length, standard.contents().size());
        assertThrows(ApiProblem.class, () -> new CatalogExchangeResource.Selection(null, null).contents());
        assertThrows(ApiProblem.class, () -> new CatalogExchangeResource.Selection(List.of(), List.of()).contents());
    }

    @Test void templatesUseTheExactPublicSchema(@TempDir Path temp) throws Exception {
        Path path = temp.resolve("templates.zip");
        CatalogFiles.templates(path);
        try (var zip = new ZipFile(path.toFile())) {
            assertEquals(values().length, zip.size());
            for (var part : values()) {
                var item = zip.getEntry("stockify-data/" + part.filename);
                assertNotNull(item);
                var header = new String(zip.getInputStream(item).readAllBytes(), UTF_8);
                assertEquals(String.join(",", part.columns) + "\n", header);
                for (String secret : List.of("password_hash", "recorded_by", "original_csv", "owner_id", "portfolio_id"))
                    assertFalse(part.columns.contains(secret));
            }
        }
    }

    @Test void csvAndZipStreamTheSameUnmodifiedRecordsToCopy(@TempDir Path temp) throws Exception {
        var path = temp.resolve("batch");
        var header = "\uFEFF\"isin\";source;currency;quote_date;close_price\r\n";
        var data = "DE0000000001;BULK;EUR;2024-01-02;5.000000000000000001\r\n";
        var records = new ArrayList<String>();
        CatalogFiles.CsvSink copy = (sql, input) -> {
            assertTrue(sql.startsWith("COPY exchange_prices(isin,source,currency,quote_date,close_price)"));
            assertTrue(sql.contains("DELIMITER ';'"));
            records.add(new String(input.readAllBytes(), UTF_8));
            return 1;
        };
        Files.writeString(path, header + data);
        assertEquals(Set.of(PRICES), CatalogFiles.read(copy, path, true));
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (String name : List.of("prices.csv", DIRECTORY + "prices-0002.csv", "__MACOSX/._prices.csv")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write((header + data).getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        assertEquals(Set.of(PRICES), CatalogFiles.read(copy, path, false));
        assertEquals(List.of(data, data, data), records);
    }

    @Test void duplicateLogicalFilesAndTrailingCorruptionFailTheTransfer(@TempDir Path temp) throws Exception {
        var path = temp.resolve("bad.zip");
        for (boolean duplicate : List.of(true, false)) {
            try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
                zip.setLevel(0);
                for (String name : duplicate ? List.of("catalog.csv", DIRECTORY + "catalog.csv") : List.of("catalog.csv")) {
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write("id,name,kind,symbol,currency\na,Example,STOCK,ABC,EUR\n".getBytes(UTF_8));
                    zip.closeEntry();
                }
            }
            if (!duplicate) {
                var bytes = Files.readAllBytes(path);
                int offset = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("Example");
                assertTrue(offset > 0);
                bytes[offset] = 'Z';
                Files.write(path, bytes);
            }
            assertThrows(ApiProblem.class, () -> CatalogFiles.read((sql, input) -> input.transferTo(OutputStream.nullOutputStream()), path, false));
        }
    }

    @Test void priceFilesSplitAfterExactly256MiBAndRepeatTheHeader(@TempDir Path temp) throws Exception {
        byte[] header = (String.join(",", PRICES.columns) + "\n").getBytes(UTF_8);
        int mib = 1024 * 1024;
        // Reuse a single buffer to exercise the real ZIP boundary with bounded memory.
        var block = ("A".repeat(mib - 3) + ",1\n").getBytes(UTF_8);
        var rows = new ArrayDeque<>(Collections.nCopies(255, block));
        rows.add(("B".repeat(mib - header.length - 3) + ",2\n").getBytes(UTF_8));
        var next = "\"line\nbreak\",21\n".getBytes(UTF_8);
        rows.add(next);
        var path = temp.resolve("prices.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.setLevel(Deflater.BEST_SPEED);
            zip.putNextEntry(new ZipEntry(DIRECTORY + PRICES.filename));
            zip.write(header);
            CatalogFiles.writePriceRows(rows::poll, zip, zip, header);
        }
        try (var zip = new ZipFile(path.toFile())) {
            assertEquals(2, zip.size());
            assertEquals(256L * mib, zip.getEntry(DIRECTORY + PRICES.filename).getSize());
            var second = zip.getEntry(DIRECTORY + "prices-0002.csv");
            assertEquals(new String(header, UTF_8) + new String(next, UTF_8),
                    new String(zip.getInputStream(second).readAllBytes(), UTF_8));
        }
    }

    @Test void compressedLimitAcceptsExactly512MiB() throws IOException {
        var stream = ExchangeFiles.bounded(OutputStream.nullOutputStream(), ExchangeFiles.FILE_LIMIT);
        byte[] mib = new byte[1024 * 1024];
        for (int i = 0; i < 512; i++) stream.write(mib);
        assertThrows(ApiProblem.class, () -> stream.write(0));
    }

    @Test void expandedBudgetIsSharedAcrossEntriesAndAllowsExactSize() {
        var budget = new ExchangeFiles.Budget(ExchangeFiles.EXPANDED_LIMIT);
        for (int i = 0; i < 4; i++) budget.take(1024 * 1024 * 1024);
        budget.take(-1);
        assertThrows(ApiProblem.class, () -> budget.take(1));
    }
}
