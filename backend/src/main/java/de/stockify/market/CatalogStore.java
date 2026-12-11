package de.stockify.market;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import static de.stockify.market.MarketModels.*;

@ApplicationScoped
public class CatalogStore {

    @Inject
    DataSource db;

    @Inject
    MarketStore market;

    public record Profile(InstrumentInput instrument, String description, String issuer, String industry, String companyDescription,
        String issuerCountry, String benchmark, BigDecimal expenseRatio, String distribution, String replication, String providerSymbol,
        String quoteCurrency, boolean syncEnabled, boolean syncFundamentals, String secCik) {
    }

    public record Valuation(LocalDate date, String source, BigDecimal peTtm) {
    }

    public record Identifier(String brokerId, String isin, String name, String source) {
    }

    public record LegacyPrice(long id, String instrumentId, LocalDate date, String currency, BigDecimal close) {
    }

    record MarketData(String id, String name, String symbol, String isin, InstrumentKind kind, String providerSymbol,
                      String providerCurrency, boolean scheduled, Quote latestQuote, LocalDate latestProviderQuote,
                      LocalDate latestAnnualReport, LocalDate latestQuarterlyReport, String secCik, boolean ambiguousSecCik, java.time.Instant lastReportImport) {}

    record Quote(LocalDate date, String close, String currency, String source) {}

    static PreparedStatement query(Connection connection, String sql, Object... args) throws SQLException {
        var statement = connection.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
        return statement;
    }

    static void update(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = query(connection, sql, args)) {
            statement.executeUpdate();
        }
    }

    private interface Read<T> {

        T read(ResultSet row) throws SQLException;
    }

    private <T> List<T> rows(String sql, Read<T> read, Object... args) {
        try (var connection = db.getConnection();
            var statement = query(connection, sql, args);
            var row = statement.executeQuery()) {
            var result = new ArrayList<T>();
            while (row.next()) result.add(read.read(row));
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read catalogue", e);
        }
    }

    public record Organization(String name, String industry, String description, String country, String secCik) {
    }

    public List<Organization> organizations() {
        return rows("SELECT name,industry_name,description,country,sec_cik FROM organization ORDER BY name", row -> new Organization(row.getString(1),
            row.getString(2), row.getString(3), row.getString(4), row.getString(5)));
    }

    public Profile profile(String id) {
        return rows("""
            SELECT i.*,o.sec_cik,o.name issuer,o.industry_name,o.description company_description,o.country issuer_country,
                   fp.benchmark,fp.expense_ratio_pct,fp.distribution,fp.replication,substr(f.source,7) provider_symbol,
                   l.currency quote_currency,s.enabled,s.fundamentals
            FROM instrument i LEFT JOIN organization o ON o.id=i.issuer_id
            LEFT JOIN fund_profile fp ON fp.instrument_id=i.id LEFT JOIN instrument_sync s ON s.instrument_id=i.id
            LEFT JOIN market_price_feed f ON f.id=s.feed_id LEFT JOIN market_listing l ON l.id=f.listing_id WHERE i.id=?
            """, row -> new Profile(new InstrumentInput(id, row.getString("isin"), row.getString("symbol"), row.getString("name"),
                InstrumentKind.valueOf(row.getString("kind")), row.getString("currency"), row.getString("sector"), row.getString("country")),
                row.getString("description"), row.getString("issuer"), row.getString("industry_name"), row.getString("company_description"),
                row.getString("issuer_country"), row.getString("benchmark"), row.getBigDecimal("expense_ratio_pct"), row.getString("distribution"),
                row.getString("replication"), row.getString("provider_symbol"), row.getString("quote_currency"), row.getBoolean("enabled"),
                row.getBoolean("fundamentals"), row.getString("sec_cik")), id).stream().findFirst().orElseThrow(() -> ApiProblem.notFound("Instrument does not exist."));
    }

    List<String> dueSecReports() {
        return rows("""
            SELECT i.id FROM instrument i JOIN organization o ON o.id=i.issuer_id
            LEFT JOIN financial_report_import r ON r.instrument_id=i.id AND r.source=('SEC.' || o.sec_cik)
            WHERE i.kind='STOCK' AND o.sec_cik IS NOT NULL
              AND (r.last_imported_at IS NULL OR r.last_imported_at < now() - interval '7 days')
            ORDER BY r.last_imported_at NULLS FIRST, i.id
            """, row -> row.getString(1));
    }

    List<MarketData> marketData() {
        return rows("""
            SELECT i.id,i.name,i.symbol,i.isin,i.kind,substr(feed.source,7) provider_symbol,l.currency provider_currency,s.enabled,
                   (SELECT max(last_imported_at) FROM financial_report_import WHERE instrument_id=i.id) last_import,
                   o.sec_cik,latest.quote_date,latest.close_price,latest.currency quote_currency,latest.source quote_source,
                   mapped.quote_date provider_date,reports.annual,reports.quarterly,reports.sec_count,reports.sec_source
            FROM instrument i LEFT JOIN organization o ON o.id=i.issuer_id
            LEFT JOIN instrument_sync s ON s.instrument_id=i.id
            LEFT JOIN market_price_feed feed ON feed.id=s.feed_id LEFT JOIN market_listing l ON l.id=feed.listing_id
            LEFT JOIN LATERAL (
                SELECT quote_date,close_price,currency,source FROM instrument_price
                WHERE instrument_id=i.id AND quote_date<=current_date
                ORDER BY quote_date DESC,(feed_id=s.feed_id) DESC NULLS LAST,feed_id LIMIT 1
            ) latest ON true
            LEFT JOIN LATERAL (
                SELECT quote_date FROM market_price WHERE feed_id=s.feed_id AND quote_date<=current_date
                ORDER BY quote_date DESC LIMIT 1
            ) mapped ON true
            LEFT JOIN LATERAL (
                SELECT max(period_end) FILTER (WHERE fiscal_period='FY') annual,
                       max(period_end) FILTER (WHERE fiscal_period<>'FY') quarterly,
                       count(DISTINCT source) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_count,
                       min(source) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_source
                FROM reported_fundamentals WHERE instrument_id=i.id AND i.kind='STOCK'
            ) reports ON true
            ORDER BY lower(i.name),i.id
            """, row -> {
            var date = row.getObject("quote_date", LocalDate.class);
            var quote = date == null ? null : new Quote(date, MarketStore.decimalText(row.getBigDecimal("close_price")),
                    row.getString("quote_currency"), row.getString("quote_source"));
            long secCount = row.getLong("sec_count");
            return new MarketData(row.getString("id"), row.getString("name"), row.getString("symbol"), row.getString("isin"),
                    InstrumentKind.valueOf(row.getString("kind")), row.getString("provider_symbol"), row.getString("provider_currency"),
                    row.getBoolean("enabled"), quote, row.getObject("provider_date", LocalDate.class),
                    row.getObject("annual", LocalDate.class), row.getObject("quarterly", LocalDate.class),
                    row.getString("sec_cik") != null ? row.getString("sec_cik") : secCount == 1 ? row.getString("sec_source").substring(4) : null,
                    row.getString("sec_cik") == null && secCount > 1,
                    row.getTimestamp("last_import") == null ? null : row.getTimestamp("last_import").toInstant());
        });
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
                LEFT JOIN organization o ON o.id=i.issuer_id WHERE i.id=? FOR UPDATE OF i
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
            String issuer = clean(profile.issuer(), 200);
            String industry = clean(profile.industry(), 100);
            if (industry != null)
                update(connection, "INSERT INTO industry(name) VALUES (?) ON CONFLICT DO NOTHING", industry);
            String cik = profile.secCik() == null || profile.secCik().isBlank() ? null : SecEdgarClient.cik(profile.secCik());
            if (issuer == null && cik != null) {
                issuer = previousIssuerName == null ? instrument.name() : previousIssuerName;
            }
            Long organization = null;
            if (issuer != null) {
                try (var statement = query(connection, """
                    INSERT INTO organization(name,industry_name,description,country,sec_cik) VALUES (?,?,?,?,?)
                    ON CONFLICT(name) DO UPDATE SET name=excluded.name
                    RETURNING id,sec_cik
                    """, issuer, industry, clean(profile.companyDescription(), 8000), clean(profile.issuerCountry(), 80), cik);
                    var row = statement.executeQuery()) {
                    row.next();
                    organization = row.getLong(1);
                    if (!organization.equals(previousIssuer) && cik != null) {
                        String storedCik = row.getString("sec_cik");
                        if (storedCik == null) update(connection, "UPDATE organization SET sec_cik=? WHERE id=?", cik, organization);
                        else if (!storedCik.equals(cik)) throw ApiProblem.conflict("Für dieses Unternehmen ist bereits eine andere SEC-CIK hinterlegt.");
                    }
                    if (organization.equals(previousIssuer)) {
                        update(connection, "UPDATE organization SET industry_name=?,description=?,country=?,sec_cik=CASE WHEN ? THEN sec_cik ELSE ? END WHERE id=?", industry,
                            clean(profile.companyDescription(), 8000), clean(profile.issuerCountry(), 80), profile.secCik()==null, cik, organization);
                    }
                }
            } else if (industry != null || clean(profile.companyDescription(), 8000) != null || clean(profile.issuerCountry(), 80) != null) {
                throw ApiProblem.badRequest("Name the organization for its company profile.");
            }
            update(connection,
                "UPDATE instrument SET isin=?,symbol=?,name=?,currency=?,sector=?,country=?,description=?,issuer_id=? WHERE id=?",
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
                MarketSync.Mapping mapping = MarketSync.providerMapping(providerSymbol, profile.quoteCurrency(), profile.syncFundamentals());
                if (profile.syncFundamentals() && instrument.kind() != InstrumentKind.STOCK)
                    throw ApiProblem.badRequest("Fundamentals require a stock.");
                update(connection, """
                    INSERT INTO instrument_sync VALUES (?,ensure_price_feed(?,?,?),?,?)
                    ON CONFLICT(instrument_id) DO UPDATE SET feed_id=excluded.feed_id,enabled=excluded.enabled,fundamentals=excluded.fundamentals
                    """, id, id, mapping.source(), mapping.currency(), profile.syncEnabled(), profile.syncFundamentals());
            } else {
                if (profile.syncEnabled())
                    throw ApiProblem.badRequest("Enter a provider symbol to enable sync.");
                update(connection, "UPDATE instrument_sync SET feed_id=NULL,enabled=false,fundamentals=false WHERE instrument_id=?", id);
            }
        } catch (SQLException e) {
            if ("P0001".equals(e.getSQLState()))
                throw ApiProblem.conflict("Unternehmensberichte derselben Quelle und Periode widersprechen sich. Prüfe die historischen Zahlen vor der Zuordnung.");
            if ("23505".equals(e.getSQLState()))
                throw ApiProblem.conflict("This identifier is already in use.");
            if ("23514".equals(e.getSQLState()) || "22003".equals(e.getSQLState()))
                throw ApiProblem.badRequest("Invalid profile value.");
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

    @Transactional
    public void seedMappings(Map<String, MarketSync.Mapping> defaults) {
        try (var connection = db.getConnection()) {
            for (var entry : defaults.entrySet()) {
                var m = entry.getValue();
                update(connection, """
                    INSERT INTO instrument_sync
                    SELECT id,ensure_price_feed(id,?,?),true,? FROM instrument WHERE id=?
                    AND NOT EXISTS (SELECT 1 FROM instrument_sync WHERE instrument_id=instrument.id)
                    ON CONFLICT DO NOTHING
                    """, m.source(), m.currency(), m.fundamentals(), entry.getKey());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot initialize market feeds", e);
        }
    }

    Map<String, MarketSync.Mapping> activeMappings() {
        var result = new LinkedHashMap<String, MarketSync.Mapping>();
        var mappings = rows("""
            SELECT s.instrument_id,substr(f.source,7),l.currency,s.fundamentals
            FROM instrument_sync s JOIN market_price_feed f ON f.id=s.feed_id JOIN market_listing l ON l.id=f.listing_id WHERE s.enabled ORDER BY s.instrument_id
            """, row -> Map.entry(row.getString(1), new MarketSync.Mapping(row.getString(2), row.getString(3), row.getBoolean(4))));
        mappings.forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    public List<Valuation> valuations(String id) {
        return rows("SELECT as_of_date,source,pe_ttm FROM instrument_valuation WHERE instrument_id=? ORDER BY as_of_date DESC,source",
            row -> new Valuation(row.getObject(1, LocalDate.class), row.getString(2), row.getBigDecimal(3)), id);
    }

    @Transactional
    public void valuation(String id, Valuation v) {
        if (market.instrument(id).kind() != InstrumentKind.STOCK || v == null || v.peTtm() == null || v.peTtm().signum() <= 0)
            throw ApiProblem.badRequest("A positive trailing P/E and a stock are required.");
        MarketValidation.numericPrecision(v.peTtm(), "P/E");
        try (var connection = db.getConnection()) {
            update(connection,
                "INSERT INTO instrument_valuation VALUES (?,?,?,?) ON CONFLICT(instrument_id,source,as_of_date) DO UPDATE SET pe_ttm=excluded.pe_ttm",
                id, MarketValidation.calendarDate(v.date(), "Valuation date"), MarketValidation.source(v.source()), v.peTtm());
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save valuation", e);
        }
    }

    public record Comparison(String instrumentId, String currency, BigDecimal peBefore, BigDecimal peAfter, BigDecimal closeBefore,
        BigDecimal closeAfter) {
    }

    public List<Comparison> compare(UUID owner, String portfolio, LocalDate from, LocalDate to, String source, boolean adjusted) {
        MarketValidation.calendarDate(from, "From");
        MarketValidation.calendarDate(to, "To");
        if (!from.isBefore(to))
            throw ApiProblem.badRequest("Der zweite Stichtag muss nach dem ersten liegen.");
        return rows("SELECT * FROM stocks_with_falling_pe(?,?,?,?,?,?) ORDER BY instrument_id", row -> new Comparison(row.getString("instrument_id"),
            row.getString("currency"), row.getBigDecimal("pe_before"), row.getBigDecimal("pe_after"), row.getBigDecimal("close_before"),
            row.getBigDecimal("close_after")), owner, portfolio, from, to, MarketValidation.source(source), adjusted);
    }

    public List<Identifier> pending() {
        return rows("SELECT DISTINCT broker_id,isin,name,payload->>'source' FROM pending_identifier n JOIN pending_import p ON p.id=n.import_id WHERE resolved_id IS NULL ORDER BY name,broker_id",
            row -> new Identifier(row.getString(1), row.getString(2), row.getString(3), row.getString(4)));
    }

    @Transactional
    public void resolve(String id, Identifier item) {
        var instrument = market.instrument(id);
        if (item == null || (item.isin() != null && !item.isin().equals(instrument.isin())))
            throw ApiProblem.badRequest("ISIN must match the selected instrument.");
        try (var connection = db.getConnection()) {
            try (var statement = query(connection, """
                UPDATE pending_identifier n SET resolved_id=? FROM pending_import p
                WHERE p.id=n.import_id AND p.payload->>'source'=? AND broker_id=? AND isin IS NOT DISTINCT FROM ?
                  AND name=? AND resolved_id IS NULL
                """, id, item.source(), item.brokerId(), item.isin(), item.name())) {
                if (statement.executeUpdate() == 0)
                    throw ApiProblem.conflict("Identifier already resolved.");
            }
            if (item.isin() == null) {
                try (var statement = query(connection, """
                    INSERT INTO broker_instrument_alias VALUES (?,?,?,?)
                    ON CONFLICT(source,broker_id,broker_name) DO UPDATE SET instrument_id=excluded.instrument_id
                    WHERE broker_instrument_alias.instrument_id=excluded.instrument_id
                    """, item.source(), item.brokerId(), item.name(), id)) {
                    if (statement.executeUpdate() == 0)
                        throw ApiProblem.conflict("Provider identifier already assigned.");
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot resolve identifier", e);
        }
    }

    public List<LegacyPrice> legacy() {
        return rows("SELECT review_id,instrument_id,quote_date,currency,close_price FROM legacy_manual_price WHERE reviewed_at IS NULL ORDER BY instrument_id,quote_date,review_id",
            row -> new LegacyPrice(row.getLong(1), row.getString(2), row.getObject(3, LocalDate.class), row.getString(4),
            row.getBigDecimal(5)));
    }

    @Transactional
    public void publish(long id) {
        try (var connection = db.getConnection()) {
            try (var lock = query(connection,
                "SELECT i.id FROM instrument i JOIN legacy_manual_price p ON p.instrument_id=i.id WHERE p.review_id=? FOR UPDATE OF i", id);
                var locked = lock.executeQuery()) {
                if (!locked.next())
                    throw ApiProblem.notFound("Unknown legacy quote.");
            }
            try (var statement = query(connection, "SELECT * FROM legacy_manual_price WHERE review_id=? AND reviewed_at IS NULL FOR UPDATE",
                id);
                var row = statement.executeQuery()) {
                if (!row.next())
                    throw ApiProblem.conflict("This observation was already reviewed.");
                var date = row.getObject("quote_date", LocalDate.class);
                var price = new PriceInput(date, row.getBigDecimal("open_price"), row.getBigDecimal("high_price"), row.getBigDecimal("low_price"),
                    row.getBigDecimal("close_price"), row.getBigDecimal("volume"), row.getObject("recorded_at",
                    java.time.OffsetDateTime.class));
                market.upsertPrices(row.getString("instrument_id"), new PriceBatchInput("MANUAL", row.getString("currency"),
                    List.of(price)));
                update(connection, "UPDATE legacy_manual_price SET reviewed_at=now() WHERE instrument_id=? AND quote_date=? AND currency=?",
                    row.getString("instrument_id"), date, row.getString("currency"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot publish legacy observation", e);
        }
    }
}
