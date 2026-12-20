package de.stockify.marketdata;

import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketJdbc.decimalText;
import static de.stockify.shared.Jdbc.query;

@jakarta.enterprise.context.ApplicationScoped
public class MarketEventsService {
    private final DataSource db;

    @Inject
    public MarketEventsService(DataSource db) {
        this.db = db;
    }

    public record ActionInput(String instrumentId, LocalDate exDate, BigDecimal newUnits, BigDecimal oldUnits, String source) {}
    public record Action(UUID id, String instrumentId, String name, LocalDate exDate, int newUnits, int oldUnits, String source) {}
    public record RateInput(LocalDate date, BigDecimal rate) {}
    public record RatesInput(String baseCurrency, String quoteCurrency, String source, List<RateInput> rates) {}
    public record Rate(String baseCurrency, String quoteCurrency, LocalDate date, String rate, String source) {}
    public record Changes(int changed) {}

    public List<Action> actions(String instrumentId) {
        String id = instrumentId == null ? null : MarketValidation.instrumentId(instrumentId);
        try (var conn=db.getConnection(); var stmt=query(conn, """
                SELECT a.id,i.id,i.name,a.ex_date,a.new_units,a.old_units,d.source
                FROM corporate_action a JOIN instrument i ON i.id=a.instrument_id
                JOIN source_catalog d ON d.id=a.source_id
                WHERE a.instrument_id=coalesce(?,a.instrument_id)
                ORDER BY a.ex_date DESC,i.id
                """,id); var rows=stmt.executeQuery()) {
            var result=new ArrayList<Action>();
            while (rows.next()) result.add(new Action(rows.getObject(1,UUID.class), rows.getString(2),
                    rows.getString(3),rows.getObject(4,LocalDate.class),rows.getInt(5),rows.getInt(6),rows.getString(7)));
            return result;
        } catch (SQLException ex) { throw databaseError(ex); }
    }

    private static boolean validUnits(BigDecimal units) {
        return units != null && units.signum() > 0 && units.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0
                && units.stripTrailingZeros().scale() <= 0;
    }

    @Transactional
    public Changes register(ActionInput action, UUID userId) {

        if (action==null || !validUnits(action.newUnits()) || !validUnits(action.oldUnits())
                || action.newUnits().compareTo(action.oldUnits())==0)
            throw ApiProblem.badRequest("Das Splitverhältnis benötigt zwei verschiedene positive ganze Zahlen.");
        String id=MarketValidation.instrumentId(action.instrumentId());
        var date=MarketValidation.calendarDate(action.exDate(),"Ex-date");
        String source=MarketValidation.source(action.source());
        try (var conn=db.getConnection()) {
            MarketJdbc.requireInstrument(conn,id);
            try (var insert=query(conn,"""
                    INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id,recorded_by)
                    VALUES (?,?,?,?,resolve_source(?),?) ON CONFLICT(instrument_id,ex_date) DO NOTHING
                    """,id,date,action.newUnits().intValueExact(),action.oldUnits().intValueExact(),source,userId)) {
                if (insert.executeUpdate()==1) return new Changes(1);
            }
            try (var existing=query(conn,"""
                    SELECT 1 FROM corporate_action WHERE instrument_id=? AND ex_date=?
                    AND new_units::bigint*?=old_units::bigint*?
                    """,id,date,action.oldUnits().intValueExact(),action.newUnits().intValueExact()); var rows=existing.executeQuery()) {
                if (rows.next()) return new Changes(0);
                throw ApiProblem.conflict("An diesem Ex-Tag ist bereits ein anderes Splitverhältnis hinterlegt.");
            }
        } catch (SQLException ex) { throw databaseError(ex); }
    }

    @Transactional
    public void remove(UUID id) {

        try (var conn=db.getConnection(); var stmt=query(conn,"DELETE FROM corporate_action WHERE id=?",id)) {
            if (stmt.executeUpdate()==0) throw ApiProblem.notFound("Split nicht gefunden.");
        } catch (SQLException ex) {
            if ("23503".equals(ex.getSQLState())) throw ApiProblem.conflict("Der Split ist bereits mit einer Buchung verknüpft.");
            throw databaseError(ex);
        }
    }

    public List<Rate> rates(String code, String target, String through) {
        String currency=code==null ? null : MarketValidation.currency(code);
        String quote=target==null ? null : MarketValidation.currency(target);
        var date=MarketValidation.queryDate(through,"To");
        try (var conn=db.getConnection(); var stmt=query(conn,"""
                SELECT c.code,q.code,r.rate_date,r.rate,d.source FROM fx_rate r
                JOIN currency c ON c.id=r.base_currency_id JOIN currency q ON q.id=r.quote_currency_id
                JOIN source_catalog d ON d.id=r.source_id
                WHERE c.code=coalesce(?,c.code) AND q.code=coalesce(?,q.code) AND r.rate_date<=coalesce(?::date,'infinity'::date)
                ORDER BY r.rate_date DESC,c.code,q.code,(d.source='MANUAL') DESC,d.source LIMIT 500
                """,currency,quote,date); var rows=stmt.executeQuery()) {
            var result=new ArrayList<Rate>();
            while (rows.next()) result.add(new Rate(rows.getString(1),rows.getString(2),rows.getObject(3,LocalDate.class),
                    decimalText(rows.getBigDecimal(4)),rows.getString(5)));
            return result;
        } catch (SQLException ex) { throw databaseError(ex); }
    }

    @Transactional
    public Changes rates(RatesInput input, UUID userId) {

        if (input==null || input.rates()==null || input.rates().isEmpty() || input.rates().size()>5000)
            throw ApiProblem.badRequest("Bitte 1 bis 5000 Wechselkurse angeben.");
        String currency=MarketValidation.currency(input.baseCurrency());
        String quote=MarketValidation.currency(input.quoteCurrency());
        String source=MarketValidation.source(input.source());
        if (currency.equals(quote)) throw ApiProblem.badRequest("Wähle zwei verschiedene Währungen.");
        if ("ECB".equals(source) && !"EUR".equals(currency))
            throw ApiProblem.badRequest("EZB-Kurse benötigen EUR als Basiswährung.");
        var dates=new HashSet<LocalDate>();
        for (var rate : input.rates()) {
            if (rate==null || rate.rate()==null || rate.rate().signum()<=0 ||
                    !dates.add(MarketValidation.calendarDate(rate.date(),"Rate date")))
                throw ApiProblem.badRequest("Pro Datum genau einen positiven Wechselkurs angeben.");
            MarketValidation.numericPrecision(rate.rate(),"Exchange rate");
        }
        try (var conn=db.getConnection(); var stmt=conn.prepareStatement("""
                INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,rate,source_id,recorded_by)
                VALUES (resolve_currency(?),resolve_currency(?),?,?,resolve_source(?),?)
                ON CONFLICT(base_currency_id,quote_currency_id,rate_date,source_id) DO UPDATE SET
                    rate=excluded.rate, recorded_by=excluded.recorded_by, recorded_at=now(),
                    source_updated_at=NULL
                WHERE fx_rate.rate<>excluded.rate
                """)) {
            for (var rate : input.rates().stream().sorted(java.util.Comparator.comparing(RateInput::date)).toList()) {
                stmt.setString(1,currency);
                stmt.setString(2,quote);
                stmt.setObject(3,rate.date());
                stmt.setBigDecimal(4,rate.rate());
                stmt.setString(5,source);
                stmt.setObject(6,userId);
                stmt.addBatch();
            }
            return new Changes(java.util.Arrays.stream(stmt.executeBatch()).sum());
        } catch (SQLException ex) {
            if ("23505".equals(ex.getSQLState()))
                throw ApiProblem.conflict("Für diese Quelle und diesen Tag ist bereits der Gegenkurs gespeichert.");
            throw databaseError(ex);
        }
    }

    private static RuntimeException databaseError(SQLException ex) {
        if ("23514".equals(ex.getSQLState())) return ApiProblem.badRequest("Unbekannte Währung oder ungültiger Wert.");
        return new IllegalStateException("Fehler beim Zugriff auf Kapitalmaßnahmen oder Wechselkurse.",ex);
    }
}
