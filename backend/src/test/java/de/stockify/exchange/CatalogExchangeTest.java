package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.io.*;
import java.util.ArrayDeque;
import java.util.List;
import java.util.zip.*;
import org.junit.jupiter.api.Test;

import static de.stockify.exchange.CatalogExchangeData.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CatalogExchangeTest {
    @Test void catalogAcceptsBomAndReorderedRequiredColumns() {
        assertEquals("name,id,currency,kind,symbol", CATALOG.importColumns("\uFEFFname;id;currency;kind;symbol", ';'));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns("id,name,symbol,currency", ','));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns("id,name,symbol,currency,kind,id", ','));
        assertThrows(ApiProblem.class, () -> CATALOG.importColumns("id,name,symbol,currency,kind,password_hash", ','));
    }

    @Test void canonicalFilesHaveDistinctCompleteHeaders() {
        for (var part : CatalogExchangeData.values()) {
            String header = String.join(",", part.columns);
            assertEquals(header, part.importColumns(header, ','));
        }
        assertThrows(ApiProblem.class, () -> PRICES.importColumns("instrument_id,close_price", ','));
    }

    @Test void oldReportsCanOmitPortableIssuerId() {
        String legacy = String.join(",",REPORTS.columns).replace(",issuer_uid","");
        assertEquals(legacy,REPORTS.importColumns(legacy,','));
        assertTrue(CATALOG.columns.contains("issuer_uid"));
        assertTrue(REPORTS.columns.contains("issuer_uid"));
        assertThrows(ApiProblem.class, () -> REPORTS.importColumns(legacy.replace(",source",""),','));
    }

    @Test void largePriceExportsRepeatHeadersAndPreserveCompleteRows() throws Exception {
        byte[] header = "symbol,close_price\n".getBytes(UTF_8);
        var first = "\"line\nbreak\",21\n".getBytes(UTF_8);
        var second = "ETF,7\n".getBytes(UTF_8);
        var rows = new ArrayDeque<>(List.of(first, second));
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry(PRICES.entry));
            zip.write(header);
            CatalogExchange.writePriceRows(rows::poll, zip, zip, header, header.length + first.length);
        }
        try (var zip = new ZipInputStream(new ByteArrayInputStream(buffer.toByteArray()))) {
            for (var row : List.of(first, second)) {
                String name = zip.getNextEntry().getName();
                assertEquals(row == first ? PRICES.entry : "stockify-v1/prices-0002.csv", name);
                assertEquals(PRICES, CatalogExchangeData.forFile(name.substring("stockify-v1/".length())));
                assertEquals(new String(header, UTF_8) + new String(row, UTF_8), new String(zip.readAllBytes(), UTF_8));
            }
            assertNull(zip.getNextEntry());
        }
    }

    @Test void compressedLimitAcceptsExactly512MiB() throws IOException {
        var stream = CatalogExchange.bounded(OutputStream.nullOutputStream(), CatalogExchange.FILE_LIMIT);
        byte[] mib = new byte[1024 * 1024];
        for (int i = 0; i < 512; i++) stream.write(mib);
        assertThrows(ApiProblem.class, () -> stream.write(0));
    }

    @Test void expandedBudgetIsSharedAcrossEntriesAndAllowsExactSize() {
        var budget = new CatalogExchange.Budget(CatalogExchange.EXPANDED_LIMIT);
        for (int i = 0; i < 4; i++) budget.take(1024 * 1024 * 1024);
        budget.take(-1);
        assertThrows(ApiProblem.class, () -> budget.take(1));
    }
}
