package de.stockify.catalog;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class ValuationRepository {
    private final DataSource db;
    private final InstrumentRepository market;

    @Inject
    public ValuationRepository(DataSource db, InstrumentRepository market) {
        this.db = db;
        this.market = market;
    }

    @org.eclipse.microprofile.openapi.annotations.media.Schema(name = "CatalogValuation")
    public record Valuation(LocalDate date, String source, BigDecimal peTtm) {
    }

    public List<Valuation> valuations(String id) {
        return rows(db, "SELECT as_of_date,source,pe_ttm FROM valuation_data WHERE instrument_id=? ORDER BY as_of_date DESC,source",
            row -> new Valuation(row.getObject(1, LocalDate.class), row.getString(2), row.getBigDecimal(3)), id);
    }

    @Transactional
    public void valuation(String id, Valuation v) {
        if (market.instrument(id).kind() != InstrumentKind.STOCK || v == null || v.peTtm() == null || v.peTtm().signum() <= 0)
            throw ApiProblem.badRequest("A positive trailing P/E and a stock are required.");
        MarketValidation.numericPrecision(v.peTtm(), "P/E");
        try (var connection = db.getConnection()) {
            update(connection,
                "INSERT INTO instrument_valuation(instrument_id,as_of_date,source_id,pe_ttm) VALUES (?,?,resolve_source(?),?) ON CONFLICT(instrument_id,source_id,as_of_date) DO UPDATE SET pe_ttm=excluded.pe_ttm",
                id, MarketValidation.calendarDate(v.date(), "Valuation date"), MarketValidation.source(v.source()), v.peTtm());
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save valuation", e);
        }
    }

    public record Comparison(String instrumentId, String currency, BigDecimal peBefore, BigDecimal peAfter, BigDecimal closeBefore,
        BigDecimal closeAfter) {
    }

    public List<Comparison> compare(UUID owner, String portfolio, LocalDate from, LocalDate to, String source, boolean adjusted) {
        MarketValidation.calendarDate(from, "From");
        MarketValidation.calendarDate(to, "To");
        if (!from.isBefore(to))
            throw ApiProblem.badRequest("Der zweite Stichtag muss nach dem ersten liegen.");
        return rows(db, "SELECT * FROM stocks_with_falling_pe(?,?,?,?,?,?) ORDER BY instrument_id", row -> new Comparison(row.getString("instrument_id"),
            row.getString("currency"), row.getBigDecimal("pe_before"), row.getBigDecimal("pe_after"), row.getBigDecimal("close_before"),
            row.getBigDecimal("close_after")), owner, portfolio, from, to, MarketValidation.source(source), adjusted);
    }

}
