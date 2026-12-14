package de.stockify.catalog;

import de.stockify.marketdata.MarketJdbc;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class CatalogService {
    private final DataSource db;

    @Inject
    public CatalogService(DataSource db) {
        this.db = db;
    }

    public record Profile(
            InstrumentInput instrument,
            String description,
            String issuer,
            String industry,
            String companyDescription,
            String issuerCountry,
            String benchmark,
            BigDecimal expenseRatio,
            String distribution,
            String replication,
            String providerSymbol,
            String quoteCurrency,
            boolean syncEnabled,
            boolean syncFundamentals,
            String secCik,
            UUID issuerId) {
    }

    private static final String PROFILES = """
            SELECT i.id, i.isin,i.symbol,i.name,i.kind,i.description,currency_code(i.currency_id) AS currency,
                   sct.name sector,dom.name country,o.public_id AS issuer_uid,o.sec_cik,o.name issuer,
                   b.name industry_name,o.description company_description,oc.name issuer_country,
                   fp.benchmark,fp.expense_ratio_pct,fp.distribution,fp.replication,series.external_key provider_symbol,
                   currency_code(l.currency_id) quote_currency,s.enabled,s.fundamentals
            FROM instrument i LEFT JOIN organization_profile o ON o.id=i.issuer_id
            LEFT JOIN sector sct ON sct.id=i.sector_id LEFT JOIN country dom ON dom.id=i.country_id
            LEFT JOIN industry b ON b.id=o.industry_id LEFT JOIN country oc ON oc.id=o.country_id
            LEFT JOIN fund_profile fp ON fp.instrument_id=i.id LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
            LEFT JOIN market_price_feed f ON f.id=s.feed_id LEFT JOIN source_catalog series ON series.id=f.source_id LEFT JOIN market_listing l ON l.id=f.listing_id
            """;

    private static Profile readProfile(ResultSet row) throws SQLException {
        return new Profile(new InstrumentInput(row.getString("id"), row.getString("isin"), row.getString("symbol"), row.getString("name"),
                InstrumentKind.valueOf(row.getString("kind")), row.getString("currency"), row.getString("sector"), row.getString("country")),
                row.getString("description"), row.getString("issuer"), row.getString("industry_name"), row.getString("company_description"),
                row.getString("issuer_country"), row.getString("benchmark"), row.getBigDecimal("expense_ratio_pct"), row.getString("distribution"),
                row.getString("replication"), row.getString("provider_symbol"), row.getString("quote_currency"), row.getBoolean("enabled"),
                row.getBoolean("fundamentals"), row.getString("sec_cik"), row.getObject("issuer_uid",UUID.class));
    }

    public Profile profile(String id) {
        return rows(db, PROFILES + " WHERE i.id = ?", CatalogService::readProfile, id).stream()
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Instrument does not exist."));
    }

    public Page<Profile> profiles(String term, int offset, int limit) {
        MarketValidation.page(offset, limit);
        String search = MarketValidation.query(term);
        // Page the matching identifiers before joining the full issuer, fund and listing data.
        String sql = """
                WITH filtered AS (
                    SELECT id, name FROM instrument
                    WHERE strpos(lower(name), ?) > 0 OR strpos(lower(symbol), ?) > 0
                       OR strpos(lower(coalesce(isin, '')), ?) > 0 OR strpos(lower(id), ?) > 0
                ), page AS (SELECT id FROM filtered ORDER BY lower(name), id LIMIT ? OFFSET ?),
                profiles AS (
                """ + PROFILES + """
                    JOIN page ON page.id = i.id
                )
                SELECT profiles.*, totals.total FROM (SELECT count(*) AS total FROM filtered) totals
                LEFT JOIN profiles ON true ORDER BY lower(profiles.name), profiles.id
                """;
        try (var connection = db.getConnection();
             var statement = query(connection, sql, search, search, search, search, limit, offset);
             var result = statement.executeQuery()) {
            return MarketJdbc.page(result, "id", CatalogService::readProfile, offset, limit);
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot list instrument profiles.", error);
        }
    }

    @Transactional
    public void delete(String id) {
        MarketValidation.instrumentId(id);
        try (var connection = db.getConnection()) {
            // Remove only dependent configuration. Foreign keys from prices, reports, watchlists
            // and ledger entries reject the whole transaction if this instrument is still used.
            update(connection, "DELETE FROM fund_profile WHERE instrument_id = ?", id);
            update(connection, "DELETE FROM api_eodhd_feed WHERE instrument_id = ?", id);
            update(connection, """
                    DELETE FROM market_price_feed f USING market_listing l
                    WHERE f.listing_id = l.id AND l.instrument_id = ?
                    """, id);
            update(connection, "DELETE FROM market_listing WHERE instrument_id = ?", id);
            CatalogWrites.change(connection, "DELETE FROM instrument WHERE id = ?", id);
        } catch (SQLException error) {
            throw CatalogWrites.failure(error);
        }
    }

    @Transactional
    public void save(String id, Profile profile, boolean create) {
        if (profile == null)
            throw ApiProblem.badRequest("Instrument required.");
        var instrument = MarketValidation.instrument(profile.instrument());
        if (!instrument.id().equals(id))
            throw ApiProblem.badRequest("Instrument ID differs.");
        try (var connection = db.getConnection()) {
            Long previousIssuer = null;
            String previousIssuerName = null;
            if (!create) {
                try (var lock = query(connection, """
                        SELECT i.issuer_id,o.name FROM instrument i
                        LEFT JOIN organization_profile o ON o.id=i.issuer_id WHERE i.id=? FOR UPDATE OF i
                        """, id); var row = lock.executeQuery()) {
                    if (!row.next()) throw ApiProblem.notFound("Instrument does not exist.");
                    previousIssuer = row.getObject(1, Long.class);
                    previousIssuerName = row.getString(2);
                }
            }
            Long organization = Organizations.save(connection, profile, previousIssuer, previousIssuerName, instrument.name());
            String sql = create ? """
                    INSERT INTO instrument(isin,symbol,name,kind,currency_id,sector_id,country_id,description,issuer_id,id)
                    VALUES (?,?,?,?,resolve_currency(?),resolve_sector(?),resolve_country(?),?,?,?)
                    """ : """
                    UPDATE instrument SET isin=?,symbol=?,name=?,kind=?,currency_id=resolve_currency(?),
                        sector_id=resolve_sector(?),country_id=resolve_country(?),description=?,issuer_id=? WHERE id=?
                    """;
            update(connection, sql, instrument.isin(), instrument.symbol(), instrument.name(), instrument.kind().name(),
                    instrument.currency(), instrument.sector(), instrument.country(), clean(profile.description(), 8000), organization, id);
            if (Set.of(InstrumentKind.ETF, InstrumentKind.BOND_ETF, InstrumentKind.FUND).contains(instrument.kind())) {
                update(connection, """
                    INSERT INTO fund_profile VALUES (?,?,?,?,?) ON CONFLICT(instrument_id) DO UPDATE SET benchmark=excluded.benchmark,
                    expense_ratio_pct=excluded.expense_ratio_pct,distribution=excluded.distribution,replication=excluded.replication
                    """, id, clean(profile.benchmark(), 200), profile.expenseRatio(), clean(profile.distribution(), 24),
                        clean(profile.replication(), 100));
            }
            String providerSymbol = clean(profile.providerSymbol(), 52);
            if (providerSymbol != null) {
                FeedMapping mapping = FeedMapping.of(providerSymbol, profile.quoteCurrency(), profile.syncFundamentals());
                if (profile.syncFundamentals() && instrument.kind() != InstrumentKind.STOCK)
                    throw ApiProblem.badRequest("Fundamentals require a stock.");
                update(connection, """
                    INSERT INTO api_eodhd_feed VALUES (?,ensure_price_feed(?,?,?),?,?)
                    ON CONFLICT(instrument_id) DO UPDATE SET feed_id=excluded.feed_id,enabled=excluded.enabled,fundamentals=excluded.fundamentals
                    """, id, id, mapping.source(), mapping.currency(), profile.syncEnabled(), profile.syncFundamentals());
            } else {
                if (profile.syncEnabled())
                    throw ApiProblem.badRequest("Enter a provider symbol to enable sync.");
                update(connection, "UPDATE api_eodhd_feed SET feed_id=NULL,enabled=false,fundamentals=false WHERE instrument_id=?", id);
            }
        } catch (SQLException e) {
            if ("21000".equals(e.getSQLState())) throw MarketJdbc.databaseError(e);
            if ("P0001".equals(e.getSQLState()))
                throw ApiProblem.conflict("Die Zuordnung kollidiert mit vorhandenen Unternehmensberichten. Prüfe Emittent, Instrumententyp und historische Zahlen.");
            if ("23505".equals(e.getSQLState()))
                throw ApiProblem.conflict("ID, ISIN, Name oder SEC-CIK ist bereits vergeben.");
            if ("23514".equals(e.getSQLState()) || "22003".equals(e.getSQLState()))
                throw ApiProblem.badRequest("Ungültige Stammdaten. Prüfe Land, Währung, Instrumententyp und bestehendes Fondsprofil.");
            throw new IllegalStateException("Cannot save catalogue", e);
        }
    }

    static String clean(String value, int max) {
        if (value == null || value.isBlank())
            return null;
        if (value.strip().length() > max)
            throw ApiProblem.badRequest("Text exceeds " + max + " characters.");
        return value.strip();
    }

}
