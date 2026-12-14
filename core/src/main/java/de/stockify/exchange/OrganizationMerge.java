package de.stockify.exchange;

import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import java.sql.*;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.exchange.ExchangeRows.*;
import static de.stockify.exchange.ExchangeRows.Change.*;
import static de.stockify.shared.Jdbc.update;

final class OrganizationMerge {
    private OrganizationMerge() {}

    private record Company(long id, String cik, Long country, Long industry, String description) {}
    record Result(Long id, Change change) {}

    static Change merge(Connection db, ResultSet row) throws SQLException {
        return save(db,row,true).change;
    }

    static Result issuer(Connection db, ResultSet row) throws SQLException {
        return save(db,row,false);
    }

    // An instrument CSV can introduce its issuer without a separate organization file.
    private static Result save(Connection db, ResultSet row, boolean profile) throws SQLException {
        String name = text(row,"organization_name");
        String cik = text(row,"sec_cik");
        if (name == null) {
            if (profile || cik != null) throw ApiProblem.badRequest("Für das Unternehmen fehlt organization_name.");
            return new Result(null,SKIPPED);
        }
        if (cik != null) cik = SecIdentifier.cik(cik);
        var country = profile ? ReferenceMerge.reference(db,row,COUNTRIES) : null;
        var industry = profile ? ReferenceMerge.reference(db,row,INDUSTRIES) : null;
        String description = profile ? text(row,"description") : null;
        Company old = one(db,"""
                SELECT id,sec_cik,country_id,industry_id,description FROM organization_profile
                WHERE name=? OR sec_cik=?
                """, r -> new Company(r.getLong(1),r.getString(2),r.getObject(3,Long.class),
                        r.getObject(4,Long.class),r.getString(5)),name,cik);
        long id;
        Change change;
        if (old == null) {
            id = one(db,"""
                    INSERT INTO organization(name,country_id,industry_id,description) VALUES(?,?,?,?) RETURNING id
                    """,r -> r.getLong(1),name,country,industry,description);
            change = ADDED;
        } else {
            if (old.cik != null && cik != null && !old.cik.equals(cik))
                throw ApiProblem.conflict("Widersprüchliche SEC-CIK für " + name + ".");
            id = old.id;
            change = SKIPPED;
            if (country != null && old.country == null || industry != null && old.industry == null
                    || description != null && old.description == null) {
                update(db,"""
                        UPDATE organization SET country_id=coalesce(country_id,?),industry_id=coalesce(industry_id,?),
                            description=coalesce(description,?) WHERE id=?
                        """,country,industry,description,id);
                change = UPDATED;
            }
        }
        if (cik != null && (old == null || old.cik == null)) {
            update(db,"INSERT INTO organization_identifier VALUES (?,'SEC_CIK',?)",id,cik);
            if (old != null) change = UPDATED;
        }
        return new Result(id,change);
    }
}
