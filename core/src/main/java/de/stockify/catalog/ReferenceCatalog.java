package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;

import static de.stockify.catalog.CatalogWrites.*;
import static de.stockify.shared.Jdbc.rows;

@ApplicationScoped
class ReferenceCatalog {
    @Inject DataSource database;

    interface Named {
        String code();
        String name();
    }

    record Currency(String code, String name, String symbol) implements Named {}
    record Country(String code, String name) implements Named {}
    record Sector(String code, String name) implements Named {}
    record Industry(String code, String name, String sectorCode) implements Named {}
    record DataProvider(String code, String name) implements Named {}
    record Exchange(String code, String name, String mic) implements Named {}

    // Only these definitions supply SQL identifiers. All request values are bound parameters.
    record Table<T extends Named>(String table, String pattern, int maxName, String extra, Jdbc.Read<T> read) {
        String select() {
            String column = switch (table) {
                case "industry" -> ", (SELECT s.code FROM sector s WHERE s.id = industry.sector_id) AS sector_code";
                default -> extra == null ? "" : ", " + extra;
            };
            return "SELECT code, name" + column + " FROM " + table;
        }

        void validate(String code) {
            if (code == null || !code.matches(pattern)) throw ApiProblem.badRequest("Invalid catalog code.");
        }
    }

    static final Table<Currency> CURRENCIES = new Table<>("currency", "[A-Z]{3}", 200, "symbol",
            row -> new Currency(row.getString(1), row.getString(2), row.getString(3)));
    static final Table<Country> COUNTRIES = new Table<>("country", "[A-Z]{2}", 80, null,
            row -> new Country(row.getString(1), row.getString(2)));
    static final Table<Sector> SECTORS = new Table<>("sector", "[A-Z][A-Z0-9_]{0,99}", 100, null,
            row -> new Sector(row.getString(1), row.getString(2)));
    static final Table<Industry> INDUSTRIES = new Table<>("industry", "[A-Z][A-Z0-9_]{0,99}", 100, "sector_id",
            row -> new Industry(row.getString(1), row.getString(2), row.getString(3)));
    static final Table<DataProvider> PROVIDERS = new Table<>("data_provider", "[A-Z0-9][A-Z0-9_-]{0,63}", 200, null,
            row -> new DataProvider(row.getString(1), row.getString(2)));
    static final Table<Exchange> EXCHANGES = new Table<>("exchange", "[A-Z0-9][A-Z0-9._-]{0,63}", 200, "mic",
            row -> new Exchange(row.getString(1), row.getString(2), row.getString(3)));

    <T extends Named> List<T> list(Table<T> type) {
        return rows(database, type.select() + " WHERE code IS NOT NULL ORDER BY code", type.read);
    }

    <T extends Named> T get(Table<T> type, String code) {
        type.validate(code);
        return rows(database, type.select() + " WHERE code = ?", type.read, code).stream()
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Catalog entry not found."));
    }

    @Transactional
    <T extends Named> T save(Table<T> type, String pathCode, T input) {
        if (input == null) throw ApiProblem.badRequest("Catalog details are required.");
        type.validate(input.code());
        if (pathCode != null && !pathCode.equals(input.code())) throw ApiProblem.badRequest("Code differs from path.");
        String name = input instanceof Exchange ? CatalogService.clean(input.name(), type.maxName)
                : required(input.name(), type.maxName);
        try (var db = database.getConnection()) {
            String table = type.table;
            if (type.extra == null) {
                if (pathCode == null) change(db, "INSERT INTO " + table + " (code, name) VALUES (?, ?)", input.code(), name);
                else change(db, "UPDATE " + table + " SET name = ? WHERE code = ?", name, pathCode);
            } else {
                Object value = extraValue(db, input);
                if (pathCode == null) {
                    change(db, "INSERT INTO " + table + " (code, name, " + type.extra + ") VALUES (?, ?, ?)",
                            input.code(), name, value);
                } else {
                    change(db, "UPDATE " + table + " SET name = ?, " + type.extra + " = ? WHERE code = ?", name, value, pathCode);
                }
            }
            return get(type, input.code());
        } catch (SQLException error) {
            throw failure(error);
        }
    }

    private static Object extraValue(Connection db, Named input) throws SQLException {
        return switch (input) {
            case Currency c -> CatalogService.clean(c.symbol(), 32);
            case Industry i -> reference(db, "SELECT id FROM sector WHERE code = ?", i.sectorCode());
            case Exchange e -> {
                if (e.mic() != null && !e.mic().matches("[A-Z0-9]{4}")) throw ApiProblem.badRequest("Invalid MIC.");
                yield e.mic();
            }
            default -> throw new IllegalArgumentException("Unexpected catalog type");
        };
    }

    void delete(Table<?> type, String code) {
        type.validate(code);
        if (type == CURRENCIES && "EUR".equals(code)
                || type == PROVIDERS && Set.of("MANUAL", "EODHD", "SEC").contains(code)) {
            throw ApiProblem.conflict("This entry is required by Stockify.");
        }
        try (var db = database.getConnection()) {
            change(db, "DELETE FROM " + type.table + " WHERE code = ?", code);
        } catch (SQLException error) {
            throw failure(error);
        }
    }
}
