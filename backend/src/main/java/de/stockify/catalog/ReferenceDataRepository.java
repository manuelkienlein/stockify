package de.stockify.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class ReferenceDataRepository {
    private final DataSource db;

    @Inject
    public ReferenceDataRepository(DataSource db) {
        this.db = db;
    }

    public record Reference(@Schema(nullable = true) String code, String name) {}
    public record CurrencyOption(String code, String name, String symbol) {}
    public record IndustryOption(
            @Schema(nullable = true) String code,
            String name,
            @Schema(nullable = true) String sector) {}
    public record References(List<CurrencyOption> currencies, List<Reference> countries, List<Reference> sectors, List<IndustryOption> industries) {}

    public References references() {
        return new References(
            rows(db, "SELECT code,name,symbol FROM currency ORDER BY code", r -> new CurrencyOption(r.getString(1),r.getString(2),r.getString(3))),
            referenceOptions("SELECT code,name FROM country ORDER BY name"),
            referenceOptions("SELECT code,name FROM sector ORDER BY name"),
            rows(db, "SELECT i.code,i.name,s.name FROM industry i LEFT JOIN sector s ON s.id=i.sector_id ORDER BY i.name",
                r -> new IndustryOption(r.getString(1),r.getString(2),r.getString(3))));
    }

    private List<Reference> referenceOptions(String sql) {
        return rows(db, sql, r -> new Reference(r.getString(1),r.getString(2)));
    }

    public record Organization(
            UUID id,
            String name,
            String industry,
            String description,
            String country,
            @Schema(nullable = true) String secCik) {
    }

    public List<Organization> organizations() {
        return rows(db, "SELECT o.public_id,o.name,b.name,o.description,c.name,o.sec_cik FROM organization_profile o LEFT JOIN industry b ON b.id=o.industry_id LEFT JOIN country c ON c.id=o.country_id ORDER BY o.name", row -> new Organization(row.getObject(1,UUID.class),row.getString(2),
            row.getString(3), row.getString(4), row.getString(5),row.getString(6)));
    }

}
