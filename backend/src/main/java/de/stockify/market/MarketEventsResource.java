package de.stockify.market;

import de.stockify.auth.AccountContext;
import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static de.stockify.market.CatalogStore.query;
import static de.stockify.market.MarketStore.decimalText;

@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class MarketEventsResource {
    @Inject DataSource db;
    @Inject AccountContext account;

    public record ActionInput(String instrumentId, LocalDate exDate, BigDecimal newUnits, BigDecimal oldUnits, String source) {}
    public record Action(UUID id, String instrumentId, String name, LocalDate exDate, int newUnits, int oldUnits, String source) {}
    public record RateInput(LocalDate date, BigDecimal eurPerUnit) {}
    public record RatesInput(String currency, String source, List<RateInput> rates) {}
    public record Rate(String currency, LocalDate date, String eurPerUnit, String source) {}
    public record Changes(int changed) {}

    @GET @Path("corporate-actions")
    public List<Action> actions() {
        try (var conn=db.getConnection(); var stmt=query(conn, """
                SELECT a.id,i.id,i.name,a.ex_date,a.new_units,a.old_units,d.source
                FROM corporate_action a JOIN instrument i ON i.id=a.instrument_id
                JOIN source_catalog d ON d.id=a.source_id ORDER BY a.ex_date DESC,i.id
                """); var rows=stmt.executeQuery()) {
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

    @POST @Path("corporate-actions") @Transactional
    public Changes register(ActionInput action) {
        account.requireAdmin();
        if (action==null || !validUnits(action.newUnits()) || !validUnits(action.oldUnits())
                || action.newUnits().compareTo(action.oldUnits())==0)
            throw ApiProblem.badRequest("Das Splitverhältnis benötigt zwei verschiedene positive ganze Zahlen.");
        String id=MarketValidation.instrumentId(action.instrumentId());
        var date=MarketValidation.calendarDate(action.exDate(),"Ex-date");
        String source=MarketValidation.source(action.source());
        try (var conn=db.getConnection()) {
            MarketStore.requireInstrument(conn,id);
            try (var insert=query(conn,"""
                    INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id,recorded_by)
                    VALUES (?,?,?,?,resolve_source(?),?) ON CONFLICT(instrument_id,ex_date) DO NOTHING
                    """,id,date,action.newUnits().intValueExact(),action.oldUnits().intValueExact(),source,account.ownerId())) {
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

    @DELETE @Path("corporate-actions/{id}") @Transactional
    public void remove(@PathParam("id") UUID id) {
        account.requireAdmin();
        try (var conn=db.getConnection(); var stmt=query(conn,"DELETE FROM corporate_action WHERE id=?",id)) {
            if (stmt.executeUpdate()==0) throw ApiProblem.notFound("Split nicht gefunden.");
        } catch (SQLException ex) {
            if ("23503".equals(ex.getSQLState())) throw ApiProblem.conflict("Der Split ist bereits mit einer Buchung verknüpft.");
            throw databaseError(ex);
        }
    }

    @GET @Path("fx-rates")
    public List<Rate> rates(@QueryParam("currency") String code, @QueryParam("to") String through) {
        String currency=code==null ? null : MarketValidation.currency(code);
        var date=MarketValidation.queryDate(through,"To");
        try (var conn=db.getConnection(); var stmt=query(conn,"""
                SELECT c.code,r.rate_date,r.eur_per_unit,d.source FROM fx_rate r
                JOIN currency c ON c.id=r.currency_id JOIN source_catalog d ON d.id=r.source_id
                WHERE c.code=coalesce(?,c.code) AND r.rate_date<=coalesce(?::date,'infinity'::date)
                ORDER BY r.rate_date DESC,c.code,(d.source='MANUAL') DESC,d.source LIMIT 500
                """,currency,date); var rows=stmt.executeQuery()) {
            var result=new ArrayList<Rate>();
            while (rows.next()) result.add(new Rate(rows.getString(1),rows.getObject(2,LocalDate.class),
                    decimalText(rows.getBigDecimal(3)),rows.getString(4)));
            return result;
        } catch (SQLException ex) { throw databaseError(ex); }
    }

    @POST @Path("fx-rates") @Transactional
    public Changes rates(RatesInput input) {
        account.requireAdmin();
        if (input==null || input.rates()==null || input.rates().isEmpty() || input.rates().size()>5000)
            throw ApiProblem.badRequest("Bitte 1 bis 5000 Wechselkurse angeben.");
        String currency=MarketValidation.currency(input.currency());
        String source=MarketValidation.source(input.source());
        if (currency.equals("EUR")) throw ApiProblem.badRequest("Bitte eine Fremdwährung wählen.");
        var dates=new HashSet<LocalDate>();
        for (var rate : input.rates()) {
            if (rate==null || rate.eurPerUnit()==null || rate.eurPerUnit().signum()<=0 ||
                    !dates.add(MarketValidation.calendarDate(rate.date(),"Rate date")))
                throw ApiProblem.badRequest("Pro Datum genau einen positiven Wechselkurs angeben.");
            MarketValidation.numericPrecision(rate.eurPerUnit(),"EUR per unit");
        }
        try (var conn=db.getConnection(); var stmt=conn.prepareStatement("""
                INSERT INTO fx_rate(currency_id,rate_date,eur_per_unit,source_id,recorded_by)
                VALUES (resolve_currency(?),?,?,resolve_source(?),?)
                ON CONFLICT(currency_id,rate_date,source_id) DO UPDATE SET
                    eur_per_unit=excluded.eur_per_unit, recorded_by=excluded.recorded_by, recorded_at=now()
                WHERE fx_rate.eur_per_unit<>excluded.eur_per_unit
                """)) {
            for (var rate : input.rates().stream().sorted(java.util.Comparator.comparing(RateInput::date)).toList()) {
                stmt.setString(1,currency);
                stmt.setObject(2,rate.date());
                stmt.setBigDecimal(3,rate.eurPerUnit());
                stmt.setString(4,source);
                stmt.setObject(5,account.ownerId());
                stmt.addBatch();
            }
            return new Changes(java.util.Arrays.stream(stmt.executeBatch()).sum());
        } catch (SQLException ex) { throw databaseError(ex); }
    }

    private static RuntimeException databaseError(SQLException ex) {
        if ("23514".equals(ex.getSQLState())) return ApiProblem.badRequest("Unbekannte Währung oder ungültiger Wert.");
        return new IllegalStateException("Fehler beim Zugriff auf Kapitalmaßnahmen oder Wechselkurse.",ex);
    }
}
