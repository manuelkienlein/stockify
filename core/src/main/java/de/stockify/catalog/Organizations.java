package de.stockify.catalog;

import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.catalog.CatalogService.*;
import static de.stockify.catalog.CatalogWrites.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
class Organizations {
    @Inject DataSource database;

    record Organization(UUID id, String name, String industry, String description, String country,
                        String secCik, String industryCode, String countryCode) {}
    record OrganizationInput(String name, String industryCode, String countryCode, String description, String secCik) {}

    private static final String SELECT = """
            SELECT o.public_id, o.name, b.name AS industry, o.description, c.name AS country,
                   o.sec_cik, b.code AS industry_code, c.code AS country_code
            FROM organization_profile o
            LEFT JOIN industry b ON b.id = o.industry_id
            LEFT JOIN country c ON c.id = o.country_id
            """;

    private static Organization read(ResultSet row) throws SQLException {
        return new Organization(row.getObject("public_id", UUID.class), row.getString("name"),
                row.getString("industry"), row.getString("description"), row.getString("country"),
                row.getString("sec_cik"), row.getString("industry_code"), row.getString("country_code"));
    }

    List<Organization> list() {
        return rows(database, SELECT + " ORDER BY o.name", Organizations::read);
    }

    Organization get(UUID id) {
        return rows(database, SELECT + " WHERE o.public_id = ?", Organizations::read, id).stream()
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Organization not found."));
    }

    @Transactional
    Organization save(UUID id, OrganizationInput input) {
        if (input == null) throw ApiProblem.badRequest("Organization details are required.");
        String name = required(input.name(), 200);
        String description = clean(input.description(), 8000);
        String cik = input.secCik() == null ? null : SecIdentifier.cik(input.secCik());
        UUID uid = id == null ? UUID.randomUUID() : id;
        try (var db = database.getConnection()) {
            Long industry = reference(db, "SELECT id FROM industry WHERE code = ?", input.industryCode());
            Long country = reference(db, "SELECT id FROM country WHERE code = ?", input.countryCode());
            String sql = id == null ? """
                    INSERT INTO organization (name, description, industry_id, country_id, public_id)
                    VALUES (?, ?, ?, ?, ?) RETURNING id
                    """ : """
                    UPDATE organization SET name = ?, description = ?, industry_id = ?, country_id = ?
                    WHERE public_id = ? RETURNING id
                    """;
            try (var statement = query(db, sql, name, description, industry, country, uid);
                 var row = statement.executeQuery()) {
                if (!row.next()) throw ApiProblem.notFound("Organization not found.");
                setCik(db, row.getLong(1), cik);
            }
            return get(uid);
        } catch (SQLException error) {
            throw failure(error);
        }
    }

    @Transactional
    void delete(UUID id) {
        try (var db = database.getConnection()) {
            update(db, """
                    DELETE FROM organization_identifier WHERE organization_id =
                    (SELECT id FROM organization WHERE public_id = ?)
                    """, id);
            change(db, "DELETE FROM organization WHERE public_id = ?", id);
        } catch (SQLException error) {
            throw failure(error);
        }
    }

    private static void setCik(Connection db, long id, String cik) throws SQLException {
        if (cik == null) {
            update(db, "DELETE FROM organization_identifier WHERE organization_id = ? AND scheme = 'SEC_CIK'", id);
        } else {
            update(db, """
                    INSERT INTO organization_identifier(organization_id,scheme,identifier) VALUES (?,'SEC_CIK',?)
                    ON CONFLICT(organization_id) WHERE scheme='SEC_CIK' DO UPDATE SET identifier=excluded.identifier
                    """, id, cik);
        }
    }

    static Long save(Connection db, Profile profile, Long previous, String previousName, String instrumentName)
            throws SQLException {
        String name = clean(profile.issuer(), 200);
        String industry = clean(profile.industry(), 100);
        String description = clean(profile.companyDescription(), 8000);
        String country = clean(profile.issuerCountry(), 80);
        String cik = profile.secCik() == null || profile.secCik().isBlank() ? null : SecIdentifier.cik(profile.secCik());
        UUID uid = profile.issuerId();
        if (name == null && cik == null && uid == null) {
            if (industry != null || description != null || country != null)
                throw ApiProblem.badRequest("Für das Unternehmensprofil fehlt der Name.");
            return null;
        }
        // Linking by public ID alone must not clear a shared issuer's profile.
        if (uid != null && name == null && cik == null && industry == null && description == null && country == null) {
            try (var statement = query(db, "SELECT id FROM organization WHERE public_id = ?", uid);
                 var row = statement.executeQuery()) {
                if (!row.next()) throw ApiProblem.conflict("Unknown issuer.");
                return row.getLong(1);
            }
        }
        boolean identifierOnly = name == null && uid == null;
        if (identifierOnly) name = previousName == null ? instrumentName : previousName;

        Long id;
        String oldCik;
        try (var stmt = query(db, """
                SELECT o.id,o.public_id,o.sec_cik,o.name FROM organization_profile o
                WHERE o.id=find_organization(?,?,?)
                """, uid, name, cik); var row = stmt.executeQuery()) {
            boolean found = row.next();
            if (uid != null && (!found || !uid.equals(row.getObject("public_id",UUID.class))))
                throw ApiProblem.conflict("Die gewählte Gesellschaft ist nicht mehr verfügbar.");
            id = found ? row.getLong(1) : null;
            oldCik = found ? row.getString("sec_cik") : null;
            if (found && name == null) name = row.getString("name");
        }
        if (id == null) {
            try (var stmt = query(db, """
                    INSERT INTO organization(name,industry_id,description,country_id)
                    VALUES (?,resolve_industry(?),?,resolve_country(?)) RETURNING id
                    """, name, industry, description, country); var row = stmt.executeQuery()) {
                row.next();
                id = row.getLong(1);
            }
        } else if (id.equals(previous) && !identifierOnly) {
            // A linked profile can be renamed only with its stable ID.
            update(db, """
                    UPDATE organization SET name=?,industry_id=resolve_industry(?),description=?,country_id=resolve_country(?)
                    WHERE id=?
                    """, uid == null ? previousName : name, industry, description, country, id);
        }
        if (cik != null && !cik.equals(oldCik)) {
            if (oldCik != null && (!id.equals(previous) || uid == null))
                throw ApiProblem.conflict("Für diese Gesellschaft ist eine andere SEC-CIK hinterlegt.");
            setCik(db, id, cik);
        } else if (uid != null && id.equals(previous) && "".equals(profile.secCik())) {
            setCik(db, id, null);
        }
        return id;
    }
}
