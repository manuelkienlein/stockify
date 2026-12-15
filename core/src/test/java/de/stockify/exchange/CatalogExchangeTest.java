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
    @Test void publicFilesAreRecognizableWithoutFilenamesOrInternalKeys() {
        for (var part : values()) {
            String header = String.join(",",part.columns);
            assertEquals(header,part.importColumns(fields(header,',')));
            assertEquals(part,detect(part.columns));
            for (var column : part.columns) {
                assertFalse(column.matches(".*(^|_)(id|uid|uuid)$"),column);
            }
            assertFalse(part.query.contains("public_id"));
        }
    }

    @Test void marketDataRevisionsAreOptionalAndSeparateFromManualTimestamps() {
        for (String base : List.of(
                "isin,symbol,quote_date,currency,close_price,source,venue,listing_symbol,open_price,high_price,low_price,adjusted_close,volume,recorded_at",
                "base_currency,quote_currency,rate_date,rate,source")) {
            var part = base.startsWith("isin") ? PRICES : FX_RATES;
            for (String header : List.of(base,base + ",source_updated_at")) {
                var columns = fields(header,',');
                assertEquals(part,detect(columns));
                assertEquals(header,part.importColumns(columns));
            }
        }
    }

    @Test void rejectsImplicitEuroRatesInBothCsvAndZip() {
        var old = fields("currency,rate_date,eur_per_unit,source",',');
        assertThrows(ApiProblem.class, () -> detect(old));
        assertThrows(ApiProblem.class, () -> FX_RATES.importColumns(old));
    }

    @Test void allInstrumentFilesUseTheSameExternalKeys() {
        for (var part : List.of(INSTRUMENTS,PRICES,SPLITS,VALUATIONS,REPORTS))
            assertEquals(List.of("isin","symbol"),part.columns.subList(0,2));
        for (var part : List.of(INSTRUMENTS,ORGANIZATIONS,REPORTS))
            assertTrue(part.columns.containsAll(List.of("organization_name","sec_cik")));
        assertTrue(PRICES.query.contains("nullif(l.symbol,i.id)"));
    }

    @Test void minimalThirdPartyQuotesNeedOnlyFourColumns() {
        for (var key : List.of("isin","symbol")) {
            var header = fields("\uFEFF\"" + key + "\";CURRENCY;quote_date;close_price", ';');
            assertEquals(PRICES, detect(header));
            assertEquals(key + ",currency,quote_date,close_price", PRICES.importColumns(header));
        }
        for (var header : List.of("currency,quote_date,close_price","isin,quote_date,currency",
                "instrument_id,quote_date,currency,close_price","isin,source,quote_date,currency,close_price,isin"))
            assertThrows(ApiProblem.class, () -> PRICES.importColumns(fields(header,',')));
    }

    @Test void instrumentsAndReportsAllowReorderedFieldsAndOptionalCompanyInformation() {
        for (var header : List.of("symbol,name,kind,currency","isin,name,kind,symbol,currency,organization_name,sec_cik",
                "isin,symbol,name,kind,currency,eodhd_symbol,eodhd_currency", "symbol,name,kind,currency,eodhd_symbol",
                "symbol,period_end,currency,fiscal_year,fiscal_period,revenue,eps",
                "organization_name,sec_cik,fiscal_period,fiscal_year,period_end,currency,revenue")) {
            var columns = fields(header,',');
            assertEquals(header,detect(columns).importColumns(columns));
        }
        assertThrows(ApiProblem.class, () -> REPORTS.importColumns(fields("period_end,currency,fiscal_year,fiscal_period,revenue",',')));
        assertThrows(ApiProblem.class, () -> detect(fields("datetime,date,account_type,category,type,symbol", ',')));
        assertThrows(ApiProblem.class, () -> INSTRUMENTS.importColumns(fields("name,kind,symbol,currency,id) FROM STDIN--", ',')));
    }

    @Test void acceptsFinderMetadataButNoNestedPathsOrUnexpectedData() {
        assertNull(CatalogFiles.filename("__MACOSX/._stockify-data"));
        assertNull(CatalogFiles.filename(DIRECTORY + ".DS_Store"));
        assertEquals("instruments.csv", CatalogFiles.filename(DIRECTORY + "instruments.csv"));
        for (String name : List.of("../prices.csv", "stockify-data/nested/instruments.csv", "user.csv", "a/prices.csv", "prices-foo.csv"))
            assertThrows(ApiProblem.class, () -> CatalogFiles.filename(name));
    }

    @Test void exportSelectionDefaultsToAllPartsAndRequiresInstrumentScope() {
        var standard = new CatalogExchangeResource.Selection(List.of(), null,null);
        assertEquals(values().length, standard.contents().size());
        assertThrows(ApiProblem.class, () -> new CatalogExchangeResource.Selection(null, null,null).contents());
        assertThrows(ApiProblem.class, () -> new CatalogExchangeResource.Selection(List.of(), List.of(),null).contents());
    }

    @Test void referenceCsvHasAnUnambiguousHeader(@TempDir Path temp) throws Exception {
        var path = temp.resolve("custom.csv");
        Files.writeString(path,"sector_code,sector_name\nTEST,Test\n");
        CatalogFiles.CsvSink copy = (part,sql,input) -> {
            assertEquals(SECTORS,part);
            assertTrue(sql.startsWith("COPY exchange_sectors(sector_code,sector_name)"));
            return input.transferTo(OutputStream.nullOutputStream());
        };
        assertEquals(Set.of(SECTORS),CatalogFiles.read(copy,path,true));
        Files.writeString(path,"code,name\nTEST,Test\n");
        assertThrows(ApiProblem.class, () -> CatalogFiles.read(copy,path,true));
    }

    @Test void industriesAcceptNamesWithoutCodesAndKeepTheSameExportColumns() {
        assertEquals(List.of("industry_code","industry_name","sector_code","sector_name"),INDUSTRIES.columns);
        for (String header : List.of("industry_name,sector_name","industry_name",
                "industry_name,sector_code","sector_name,industry_code,industry_name,sector_code")) {
            var columns = fields(header,',');
            assertEquals(INDUSTRIES,detect(columns));
            assertEquals(header,INDUSTRIES.importColumns(columns));
        }
        assertThrows(ApiProblem.class, () -> INDUSTRIES.importColumns(fields("industry_code,sector_name",',')));
        assertEquals(ORGANIZATIONS,detect(fields("organization_name,industry_name",',')));
    }

    @Test void dependencyClosureAddsOnlyRequiredTypesAndCanBeDisabled() {
        assertEquals(Set.of(PRICES),ExportPlan.of(Set.of(PRICES),false).files());
        assertEquals(Set.of(PRICES,INSTRUMENTS,ORGANIZATIONS,COUNTRIES,CURRENCIES,SECTORS,INDUSTRIES,
                PROVIDERS,EXCHANGES),ExportPlan.of(Set.of(PRICES),true).files());
        assertEquals(Set.of(FX_RATES,CURRENCIES,PROVIDERS),ExportPlan.of(Set.of(FX_RATES),true).files());
        assertEquals(Set.of(INDUSTRIES,SECTORS),ExportPlan.of(Set.of(INDUSTRIES),true).files());
        assertEquals(Set.of(ORGANIZATIONS,COUNTRIES,SECTORS,INDUSTRIES),
                ExportPlan.of(Set.of(ORGANIZATIONS),true).files());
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
        CatalogFiles.CsvSink copy = (part, sql, input) -> {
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
                for (String name : duplicate ? List.of("instruments.csv", DIRECTORY + "instruments.csv") : List.of("instruments.csv")) {
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write("isin,name,kind,symbol,currency\n,Example,STOCK,ABC,EUR\n".getBytes(UTF_8));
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
            assertThrows(ApiProblem.class, () -> CatalogFiles.read((part, sql, input) -> input.transferTo(OutputStream.nullOutputStream()), path, false));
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
