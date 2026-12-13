package de.stockify.catalog;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class CatalogService {
    private final DataSource db;
    private final InstrumentRepository market;

    @Inject
    public CatalogService(DataSource db, InstrumentRepository market) {
        this.db = db;
        this.market = market;
    }

    public record Profile(
            InstrumentInput instrument,
            String description,
            String issuer,
            String industry,
            String companyDescription,
            String issuerCountry,
            String benchmark,
            @Schema(nullable = true) BigDecimal expenseRatio,
            String distribution,
            String replication,
            String providerSymbol,
            String quoteCurrency,
            boolean syncEnabled,
            boolean syncFundamentals,
            @Schema(nullable = true) String secCik,
            @Schema(nullable = true) UUID issuerId) {
    }

    public Profile profile(String id) {
        return rows(db, """
            SELECT i.isin,i.symbol,i.name,i.kind,i.description,currency_code(i.currency_id) AS currency,
                   sct.name sector,dom.name country,o.public_id AS issuer_uid,o.sec_cik,o.name issuer,
                   b.name industry_name,o.description company_description,oc.name issuer_country,
                   fp.benchmark,fp.expense_ratio_pct,fp.distribution,fp.replication,series.external_key provider_symbol,
                   currency_code(l.currency_id) quote_currency,s.enabled,s.fundamentals
            FROM instrument i LEFT JOIN organization_profile o ON o.id=i.issuer_id
            LEFT JOIN sector sct ON sct.id=i.sector_id LEFT JOIN country dom ON dom.id=i.country_id
            LEFT JOIN industry b ON b.id=o.industry_id LEFT JOIN country oc ON oc.id=o.country_id
            LEFT JOIN fund_profile fp ON fp.instrument_id=i.id LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
            LEFT JOIN market_price_feed f ON f.id=s.feed_id LEFT JOIN source_catalog series ON series.id=f.source_id LEFT JOIN market_listing l ON l.id=f.listing_id WHERE i.id=?
            """, row -> new Profile(new InstrumentInput(id, row.getString("isin"), row.getString("symbol"), row.getString("name"),
                InstrumentKind.valueOf(row.getString("kind")), row.getString("currency"), row.getString("sector"), row.getString("country")),
                row.getString("description"), row.getString("issuer"), row.getString("industry_name"), row.getString("company_description"),
                row.getString("issuer_country"), row.getString("benchmark"), row.getBigDecimal("expense_ratio_pct"), row.getString("distribution"),
                row.getString("replication"), row.getString("provider_symbol"), row.getString("quote_currency"), row.getBoolean("enabled"),
                row.getBoolean("fundamentals"), row.getString("sec_cik"), row.getObject("issuer_uid",UUID.class)),
                id).stream().findFirst().orElseThrow(() -> ApiProblem.notFound("Instrument does not exist."));
    }

    @Transactional
    public void save(String id, Profile profile, boolean create) {
        if (profile == null)
            throw ApiProblem.badRequest("Instrument required.");
        var instrument = MarketValidation.instrument(profile.instrument());
        if (!instrument.id().equals(id))
            throw ApiProblem.badRequest("Instrument ID differs.");
        try (var connection = db.getConnection()) {
            if (create)
                market.createInstrument(instrument);
            Long previousIssuer;
            String previousIssuerName;
            try (var lock = query(connection, """
                SELECT i.kind,i.issuer_id,o.name FROM instrument i
                LEFT JOIN organization_profile o ON o.id=i.issuer_id WHERE i.id=? FOR UPDATE OF i
                """, id);
                var row = lock.executeQuery()) {
                if (!row.next())
                    throw ApiProblem.notFound("Instrument does not exist.");
                previousIssuer = row.getObject(2, Long.class);
                previousIssuerName = row.getString(3);
                if (!row.getString(1).equals(instrument.kind().name())) {
                    update(connection, "UPDATE instrument SET kind=? WHERE id=?", instrument.kind().name(), id);
                }
            }
            Long organization = Organizations.save(connection, profile, previousIssuer, previousIssuerName, instrument.name());
            update(connection,
                "UPDATE instrument SET isin=?,symbol=?,name=?,currency_id=resolve_currency(?),sector_id=resolve_sector(?),country_id=resolve_country(?),description=?,issuer_id=? WHERE id=?",
                instrument.isin(), instrument.symbol(), instrument.name(), instrument.currency(), instrument.sector(), instrument.country(),
                clean(profile.description(), 8000), organization, id);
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
            if ("P0001".equals(e.getSQLState()))
                throw ApiProblem.conflict("Die Zuordnung kollidiert mit vorhandenen Unternehmensberichten. Prüfe Emittent, Instrumententyp und historische Zahlen.");
            if ("23505".equals(e.getSQLState()))
                throw ApiProblem.conflict("Name, Kennung oder SEC-CIK ist bereits einer anderen Gesellschaft oder einem anderen Instrument zugeordnet.");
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
