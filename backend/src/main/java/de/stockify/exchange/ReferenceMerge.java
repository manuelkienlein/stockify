package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.*;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.exchange.ExchangeRows.*;
import static de.stockify.exchange.ExchangeRows.Change.*;
import static de.stockify.shared.Jdbc.update;

/** Public codes and optional labels resolve directly against local reference tables. */
final class ReferenceMerge {
    private ReferenceMerge() {}

    private record Reference(long id, String code, String name, String mic, String symbol, Long sector) {}

    private static Reference find(Connection db, CatalogExchangeData part, String code, String name, String mic)
            throws SQLException {
        String table = table(part);
        String sql = "SELECT id,code,name," + (part == EXCHANGES ? "mic" : "NULL") + ","
                + (part == CURRENCIES ? "symbol" : "NULL") + ","
                + (part == INDUSTRIES ? "sector_id" : "NULL::bigint") + " FROM " + table + " WHERE code=?";
        boolean byName = part == COUNTRIES || part == SECTORS || part == INDUSTRIES;
        if (byName) sql += " OR name=?";
        if (part == EXCHANGES) sql += " OR mic=?";
        Object[] args = byName ? new Object[]{code,name} : part == EXCHANGES ? new Object[]{code,mic} : new Object[]{code};
        return one(db,sql,r -> new Reference(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
                r.getString(5),r.getObject(6,Long.class)),args);
    }

    private static String table(CatalogExchangeData part) {
        return switch (part) {
            case COUNTRIES -> "country";
            case CURRENCIES -> "currency";
            case SECTORS -> "sector";
            case INDUSTRIES -> "industry";
            case EXCHANGES -> "exchange";
            case PROVIDERS -> "data_provider";
            default -> throw new IllegalArgumentException(part.name());
        };
    }

    static Change merge(Connection db, CatalogExchangeData part, ResultSet row) throws SQLException {
        if (part != INDUSTRIES) return save(db,part,row,null);

        // An industry row can carry the full sector definition even without sectors.csv.
        String code = upper(text(row,"sector_code"));
        String name = text(row,"sector_name");
        if (code == null && name == null) return save(db,INDUSTRIES,row,null);
        Change sectorChange = name == null ? SKIPPED : save(db,SECTORS,row,null);
        var sector = find(db,SECTORS,code,name,null);
        if (sector == null)
            throw ApiProblem.badRequest("Unbekannter Sektor " + code + ". Bitte sector_name oder sectors.csv mitliefern.");
        Change industryChange = save(db,INDUSTRIES,row,sector.id);
        return industryChange == SKIPPED && sectorChange != SKIPPED ? UPDATED : industryChange;
    }

    private static Change save(Connection db, CatalogExchangeData part, ResultSet row, Long parent) throws SQLException {
        String code = upper(text(row,part.columns.get(0)));
        String name = part == EXCHANGES ? text(row,"venue_name") : required(row,part.columns.get(1));
        String mic = part == EXCHANGES ? upper(text(row,"mic")) : null;
        String symbol = part == CURRENCIES ? text(row,"symbol") : null;
        String pattern = switch (part) {
            case COUNTRIES -> "[A-Z]{2}";
            case CURRENCIES -> "[A-Z]{3}";
            case SECTORS, INDUSTRIES -> "[A-Z][A-Z0-9_]{0,99}";
            case EXCHANGES -> "[A-Z0-9][A-Z0-9._-]{0,63}";
            case PROVIDERS -> "[A-Z0-9][A-Z0-9_-]{0,63}";
            default -> throw new IllegalArgumentException();
        };
        if ((code == null && part != COUNTRIES && part != SECTORS && part != INDUSTRIES)
                || code != null && !code.matches(pattern) || mic != null && !mic.matches("[A-Z0-9]{4}"))
            throw ApiProblem.badRequest("Ungültiger Code in " + part.filename + ".");
        var old = find(db,part,code,name,mic);
        if (old == null) {
            switch (part) {
                case INDUSTRIES, SECTORS -> {
                    if (code == null) code = one(db,"SELECT 'CUSTOM_' || upper(md5(?))",r -> r.getString(1),name);
                    if (part == INDUSTRIES) update(db,"INSERT INTO industry(code,name,sector_id) VALUES(?,?,?)",code,name,parent);
                    else update(db,"INSERT INTO sector(code,name) VALUES(?,?)",code,name);
                }
                case CURRENCIES -> update(db,"INSERT INTO currency(code,name,symbol) VALUES(?,?,?)",code,name,symbol);
                case EXCHANGES -> update(db,"INSERT INTO exchange(code,name,mic) VALUES(?,?,?)",code,name,mic);
                default -> update(db,"INSERT INTO " + table(part) + "(code,name) VALUES(?,?)",code,name);
            }
            return ADDED;
        }
        if (mic != null && old.mic != null && !mic.equals(old.mic))
            throw ApiProblem.conflict("Handelsplatz " + code + " hat einen anderen MIC.");
        if (parent != null && old.sector != null && !parent.equals(old.sector))
            throw ApiProblem.conflict("Die Branche " + name + " ist bereits einem anderen Sektor zugeordnet.");
        boolean result = false;
        if (code != null && !code.equals(old.code) && part != EXCHANGES) {
            if (old.code != null && !old.code.startsWith("CUSTOM_"))
                throw ApiProblem.conflict("Code und Name in " + part.filename + " passen nicht zusammen: " + code);
            update(db,"UPDATE " + table(part) + " SET code=? WHERE id=?",code,old.id);
            result = true;
        }
        if (parent != null && old.sector == null) {
            update(db,"UPDATE industry SET sector_id=? WHERE id=?",parent,old.id);
            result = true;
        }
        if (symbol != null && old.symbol == null) {
            update(db,"UPDATE currency SET symbol=? WHERE id=?",symbol,old.id);
            result = true;
        }
        if (part == EXCHANGES && (mic != null && old.mic == null || name != null && old.name == null)) {
            update(db,"UPDATE exchange SET name=coalesce(name,?),mic=coalesce(mic,?) WHERE id=?",name,mic,old.id);
            result = true;
        }
        return result ? UPDATED : SKIPPED;
    }

    static Long reference(Connection db, ResultSet row, CatalogExchangeData part) throws SQLException {
        String root = table(part);
        String code = upper(text(row,root + "_code"));
        String name = text(row,root + "_name");
        if (code != null && name != null)
            throw ApiProblem.badRequest("Nur " + root + "_code oder " + root + "_name angeben.");
        String key = code == null ? name : code;
        if (key == null) return null;
        if (code != null && !code.matches(part == COUNTRIES ? "[A-Z]{2}" : "[A-Z][A-Z0-9_]{0,99}"))
            throw ApiProblem.badRequest("Ungültiger Code in " + root + "_code.");
        if (part == COUNTRIES) {
            var country = find(db,COUNTRIES,code,name,null);
            if (country == null) throw ApiProblem.badRequest("Unbekanntes Land " + key + ". Bitte countries.csv mitliefern.");
            return country.id;
        }
        return one(db,"SELECT resolve_" + root + "(?::varchar)", r -> r.getLong(1),key);
    }
}
