package de.stockify.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import javax.sql.DataSource;

import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class ReferenceDataRepository {
    private final DataSource db;

    @Inject
    public ReferenceDataRepository(DataSource db) {
        this.db = db;
    }

    public record Reference(String code, String name) {}
    public record CurrencyOption(String code, String name, String symbol) {}
    public record IndustryOption(
            String code,
            String name,
            String sector) {}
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
}
