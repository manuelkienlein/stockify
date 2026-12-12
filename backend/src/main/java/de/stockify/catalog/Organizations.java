package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static de.stockify.catalog.CatalogService.*;
import static de.stockify.shared.Jdbc.*;

final class Organizations {
    private Organizations() {}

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
        boolean identifierOnly = name == null && uid == null;
        if (identifierOnly) name = previousName == null ? instrumentName : previousName;

        Long id;
        String oldCik;
        try (var stmt = query(db, """
                SELECT o.id,o.public_id,o.sec_cik,o.name,o.pending_sec_cik FROM organization_profile o
                WHERE o.id=find_organization(?,?,?)
                """, uid, name, cik); var row = stmt.executeQuery()) {
            boolean found = row.next();
            if (uid != null && (!found || !uid.equals(row.getObject("public_id",UUID.class))))
                throw ApiProblem.conflict("Die gewählte Gesellschaft ist nicht mehr verfügbar.");
            id = found ? row.getLong(1) : null;
            oldCik = found ? row.getString("sec_cik") : null;
            if (found && cik != null && row.getString("pending_sec_cik") != null
                    && (uid == null || !id.equals(previous)))
                throw ApiProblem.conflict("Bitte kläre die mehrdeutige SEC-CIK direkt bei der verknüpften Gesellschaft.");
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
            update(db, """
                    INSERT INTO organization_identifier(organization_id,scheme,identifier) VALUES (?,'SEC_CIK',?)
                    ON CONFLICT(organization_id) WHERE scheme='SEC_CIK' DO UPDATE SET identifier=excluded.identifier
                    """, id, cik);
        } else if (uid != null && id.equals(previous) && "".equals(profile.secCik())) {
            update(db,"DELETE FROM organization_identifier WHERE organization_id=? AND scheme='SEC_CIK'", id);
        }
        return id;
    }
}
