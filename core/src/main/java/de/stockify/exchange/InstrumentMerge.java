package de.stockify.exchange;

import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import java.sql.*;
import java.util.UUID;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.exchange.ExchangeRows.*;
import static de.stockify.exchange.ExchangeRows.Change.*;
import static de.stockify.shared.Jdbc.query;
import static de.stockify.shared.Jdbc.update;

final class InstrumentMerge {
    private InstrumentMerge() {}

    private record Asset(String id, String isin, String name, String kind, String currency, Long issuer,
                         Long sector, Long country, String description) {}

    private static Asset find(Connection db, String column, String value) throws SQLException {
        return one(db,"""
                SELECT id,isin,name,kind,currency_code(currency_id),issuer_id,sector_id,country_id,description
                FROM instrument WHERE
                """ + column + "=?",r -> new Asset(r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                        r.getString(5),r.getObject(6,Long.class),r.getObject(7,Long.class),r.getObject(8,Long.class),
                        r.getString(9)),value);
    }

    static Change merge(Connection db, ResultSet row) throws SQLException {
        String name = required(row,"name");
        String symbol = required(row,"symbol");
        String kind = upper(required(row,"kind"));
        String currency = upper(required(row,"currency"));
        String isin = upper(text(row,"isin"));
        if (isin != null && !isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]"))
            throw ApiProblem.badRequest("Ungültige ISIN für " + symbol + ".");
        boolean crypto = isin == null && kind.equals("CRYPTO");
        String bySymbol = crypto ? "kind='CRYPTO' AND isin IS NULL AND upper(trim(symbol))"
                : "kind<>'CRYPTO' AND upper(trim(symbol))";
        Asset old = isin == null ? find(db, bySymbol, upper(symbol)) : find(db, "isin", isin);
        if (old == null && isin != null && !kind.equals("CRYPTO"))
            old = find(db,"kind<>'CRYPTO' AND isin IS NULL AND upper(trim(symbol))",upper(symbol));
        if (old != null && (!old.kind.equals(kind) || !crypto && (isin == null || old.isin == null)
                && (!old.name.equalsIgnoreCase(name) || !old.currency.equals(currency))))
            throw ApiProblem.conflict("Die Stammdaten für " + symbol + " sind nicht eindeutig. Bitte ISIN und Typ prüfen.");

        var company = OrganizationMerge.issuer(db,row);
        Long issuer = company.id();
        Long sector = old == null || old.sector == null ? ReferenceMerge.reference(db,row,SECTORS) : null;
        Long country = old == null || old.country == null ? ReferenceMerge.reference(db,row,COUNTRIES) : null;
        String description = text(row,"description");
        String id = old == null ? UUID.randomUUID().toString() : old.id;
        Change change = company.change() == SKIPPED ? SKIPPED : UPDATED;
        if (old == null) {
            update(db,"""
                    INSERT INTO instrument(id,name,kind,symbol,currency_id,isin,country_id,sector_id,description,issuer_id)
                    VALUES(?,?,?,?,resolve_currency(?),?,?,?,?,?)
                    """,id,name,kind,symbol,currency,isin,country,sector,description,issuer);
            change = ADDED;
        } else {
            if (issuer != null && old.issuer != null && !issuer.equals(old.issuer))
                throw ApiProblem.conflict("Abweichende Organisation für " + symbol + ".");
            if (isin != null && old.isin == null || country != null || sector != null || issuer != null && old.issuer == null
                    || description != null && old.description == null) {
                update(db,"""
                        UPDATE instrument SET isin=coalesce(isin,?),country_id=coalesce(country_id,?),
                            sector_id=coalesce(sector_id,?),description=coalesce(description,?),
                            issuer_id=coalesce(issuer_id,?) WHERE id=?
                        """,isin,country,sector,description,issuer,id);
                change = UPDATED;
            }
        }
        if (addEodhdFeed(db,id,row,currency) && change == SKIPPED) change = UPDATED;
        if (saveFund(db,id,row) && change == SKIPPED) change = UPDATED;
        return change;
    }

    // A catalog may supply a manual connection. Scheduling and existing mappings stay local.
    private static boolean addEodhdFeed(Connection db, String id, ResultSet row, String currency) throws SQLException {
        String symbol = text(row,"eodhd_symbol");
        String quote = text(row,"eodhd_currency");
        if (symbol == null) {
            if (quote != null) throw ApiProblem.badRequest("eodhd_currency benötigt eodhd_symbol in instruments.csv.");
            return false;
        }
        String source = "EODHD." + MarketValidation.eodhdSymbol(symbol);
        String denomination = quote == null ? currency : MarketValidation.currency(quote);
        try (var ps = query(db,"""
                INSERT INTO api_eodhd_feed(instrument_id,feed_id,enabled,fundamentals)
                SELECT ?,ensure_price_feed(?,?,?),false,false
                WHERE NOT EXISTS (SELECT FROM api_eodhd_feed WHERE instrument_id=? AND feed_id IS NOT NULL)
                ON CONFLICT(instrument_id) DO UPDATE SET feed_id=excluded.feed_id
                WHERE api_eodhd_feed.feed_id IS NULL
                """,id,id,source,denomination,id)) {
            return ps.executeUpdate() > 0;
        }
    }

    private static boolean saveFund(Connection db, String id, ResultSet row) throws SQLException {
        String benchmark = text(row,"benchmark");
        var expense = row.getBigDecimal("expense_ratio_pct");
        String distribution = text(row,"distribution");
        String replication = text(row,"replication");
        if (benchmark == null && expense == null && distribution == null && replication == null) return false;
        try (var ps = query(db,"""
                INSERT INTO fund_profile AS f(instrument_id,benchmark,expense_ratio_pct,distribution,replication)
                VALUES(?,?,?,?,?) ON CONFLICT(instrument_id) DO UPDATE SET
                    benchmark=coalesce(f.benchmark,excluded.benchmark),
                    expense_ratio_pct=coalesce(f.expense_ratio_pct,excluded.expense_ratio_pct),
                    distribution=coalesce(f.distribution,excluded.distribution),
                    replication=coalesce(f.replication,excluded.replication)
                WHERE f.benchmark IS NULL AND excluded.benchmark IS NOT NULL
                   OR f.expense_ratio_pct IS NULL AND excluded.expense_ratio_pct IS NOT NULL
                   OR f.distribution IS NULL AND excluded.distribution IS NOT NULL
                   OR f.replication IS NULL AND excluded.replication IS NOT NULL
                """,id,benchmark,expense,distribution,replication)) {
            return ps.executeUpdate()>0;
        }
    }
}
