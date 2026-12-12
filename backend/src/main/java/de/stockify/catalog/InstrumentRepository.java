package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketJdbc.*;
import static de.stockify.marketdata.MarketModels.Instrument;
import static de.stockify.marketdata.MarketModels.InstrumentInput;
import static de.stockify.marketdata.MarketModels.InstrumentKind;
import static de.stockify.marketdata.MarketModels.Page;

@ApplicationScoped
public class InstrumentRepository {
    private final DataSource dataSource;

    @Inject
    public InstrumentRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Page<Instrument> instruments(String query, int offset, int limit) {
        String sql = """
                WITH filtered AS (
                    SELECT * FROM instrument_catalog
                    WHERE strpos(lower(name), ?) > 0 OR strpos(lower(symbol), ?) > 0
                       OR strpos(lower(coalesce(isin, '')), ?) > 0 OR strpos(lower(id), ?) > 0
                ), filtered_page AS (
                    SELECT * FROM filtered ORDER BY lower(name), id LIMIT ? OFFSET ?
                )
                SELECT filtered_page.*, totals.total
                FROM (SELECT count(*) AS total FROM filtered) totals LEFT JOIN filtered_page ON true
                ORDER BY lower(filtered_page.name), filtered_page.id
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int parameter = 1; parameter <= 4; parameter++) {
                statement.setString(parameter, query);
            }
            statement.setInt(5, limit);
            statement.setInt(6, offset);
            try (ResultSet result = statement.executeQuery()) {
                return page(result, "id", this::mapInstrument, offset, limit);
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    public List<Instrument> lookup(List<String> ids) {
        String sql = "SELECT * FROM instrument_catalog WHERE id = ANY (?) ORDER BY lower(name), id";
        try (var connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql)) {
            var array = connection.createArrayOf("text", ids.toArray());
            try {
                statement.setArray(1, array);
                List<Instrument> items = new ArrayList<>();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) items.add(mapInstrument(rows));
                }
                return List.copyOf(items);
            } finally {
                array.free();
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    public Instrument instrument(String id) {
        try (Connection connection = dataSource.getConnection()) {
            return instrument(connection, id);
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    private Instrument instrument(Connection connection, String id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM instrument_catalog WHERE id=?")) {
            statement.setString(1, id);
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw ApiProblem.notFound("Instrument does not exist.");
                return mapInstrument(result);
            }
        }
    }

    @Transactional
    public Instrument createInstrument(InstrumentInput input) {
        String sql = """
                INSERT INTO instrument (id, isin, symbol, name, kind, currency_id, sector_id, country_id)
                VALUES (?, ?, ?, ?, ?, resolve_currency(?), resolve_sector(?), resolve_country(?))
                ON CONFLICT DO NOTHING
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, input.id());
            statement.setString(2, input.isin());
            statement.setString(3, input.symbol());
            statement.setString(4, input.name());
            statement.setString(5, input.kind().name());
            statement.setString(6, input.currency());
            statement.setString(7, input.sector());
            statement.setString(8, input.country());
            if (statement.executeUpdate() == 0) {
                throw ApiProblem.conflict("An instrument with this ID or ISIN already exists.");
            }
            return instrument(connection, input.id());
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    private Instrument mapInstrument(ResultSet result) throws SQLException {
        return new Instrument(
                result.getString("id"), result.getString("isin"), result.getString("symbol"), result.getString("name"),
                InstrumentKind.valueOf(result.getString("kind")), result.getString("currency"), result.getString("sector"),
                result.getString("country"), result.getObject("created_at", OffsetDateTime.class).toInstant(),
                result.getString("description"),result.getBigDecimal("pe_ttm"),result.getBigDecimal("close_price"),
                result.getObject("quote_date",LocalDate.class),result.getString("quote_currency"), result.getString("quote_source")
        );
    }

}
