-- Stockify | Bestandsprüfung vor einer Folgemigration ab V14 | PostgreSQL
-- Die Abfragen geben ausschließlich Anzahlen zurück. Sie ändern keine Daten.
-- Die Verbindung muss das V14-Schema im search_path haben. In einer eigenen
-- Sitzung ausführen. Die letzte Abfrage liest unter Umständen viele Kurse.
-- Ein Treffer zeigt Prüfbedarf. Er ist kein Auftrag zum Löschen oder Zusammenführen.

BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY;

-- 01  Zahl mehrfach verwendeter CIKs. Vor einer Eindeutigkeitsregel fachlich klären.
SELECT count(*) AS mehrfach_verwendete_ciks
FROM (
    SELECT sec_cik FROM organization
    WHERE sec_cik IS NOT NULL GROUP BY sec_cik HAVING count(*) > 1
) AS mehrfach;

-- 02  Firmenberichte, die derzeit keine Aktie über ihren Emittenten erreicht.
--     Auch Gesellschaften ohne aktive Aktien können legitime Historie besitzen.
SELECT count(*) AS firmenberichte_ohne_aktie
FROM financial_report r
WHERE r.organization_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM instrument i
      WHERE i.issuer_id = r.organization_id AND i.kind = 'STOCK'
  );

-- 03  Die V14-Sicht führt diese Paare trotz unterschiedlicher Periodenenden zusammen.
SELECT count(*) AS berichtspaare_mit_verschiedenem_ende
FROM financial_report f
JOIN instrument i ON i.id = f.instrument_id AND i.kind = 'STOCK'
JOIN financial_report c ON c.organization_id = i.issuer_id
  AND c.fiscal_year = f.fiscal_year AND c.fiscal_period = f.fiscal_period
  AND c.source = f.source AND c.currency_id = f.currency_id
WHERE c.period_end <> f.period_end;

-- 04  Bestehende Berichte unzugeordneter Aktien müssen bei der Umstellung erhalten bleiben.
SELECT count(*) AS aktienberichte_ohne_emittent
FROM financial_report r JOIN instrument i ON i.id = r.instrument_id
WHERE i.kind = 'STOCK' AND i.issuer_id IS NULL;

-- 05  Direkt erfasster Ersatzsektor weicht vom vorrangigen Branchensektor ab.
SELECT count(*) AS abweichende_ersatzsektoren
FROM instrument i JOIN organization o ON o.id = i.issuer_id
JOIN industry b ON b.id = o.industry_id
WHERE b.sector_id <> i.sector_id;

-- 06  Möglicher Rest nach einem Typwechsel oder aus einem Katalogimport.
SELECT count(*) AS unpassende_fondsprofile
FROM fund_profile f JOIN instrument i ON i.id = f.instrument_id
WHERE i.kind NOT IN ('ETF', 'BOND_ETF', 'FUND');

-- 07  Der Fremdschlüssel zum Import prüft aktuell das Depot und die Import-ID.
SELECT count(*) AS buchungen_mit_abweichender_importquelle
FROM ledger_entry e JOIN import_batch b
  ON b.portfolio_id = e.portfolio_id AND b.id = e.import_batch_id
WHERE e.source <> b.source;

-- 08  Referenzen, die das Backend beim erneuten Import quellenübergreifend prüft.
--     Die Anzahl bezieht sich auf Gruppen pro Depot und Referenz, nicht auf Zeilen.
SELECT count(*) AS mehrfach_aktive_importreferenzen
FROM (
    SELECT portfolio_id, external_reference FROM ledger_entry
    WHERE voided_at IS NULL AND source <> 'MANUAL'
      AND (external_reference LIKE 'tr:%' OR external_reference LIKE 'stockify:%')
    GROUP BY portfolio_id, external_reference
    HAVING count(DISTINCT source) > 1
) AS mehrfach;

-- 09  Vor einem möglichen NOT NULL am Eigentümer historische Depots zuordnen.
SELECT count(*) AS depots_ohne_eigentuemer FROM portfolio WHERE owner_id IS NULL;

-- 10  Gleicher Handelstag, gleiches Instrument und gleiche Währung, verschiedene
--     Schlusskurse. An verschiedenen Handelsplätzen ist das oft korrekt.
--     Der Test misst die Relevanz der Kursauswahl, keine falschen Depotwerte.
SELECT count(*) AS tage_je_instrument_und_waehrung_mit_kursauswahl
FROM (
    SELECT l.instrument_id, l.currency_id, p.quote_date
    FROM market_price p JOIN market_price_feed f ON f.id = p.feed_id
    JOIN market_listing l ON l.id = f.listing_id
    WHERE p.quote_date <= CURRENT_DATE
    GROUP BY l.instrument_id, l.currency_id, p.quote_date
    HAVING min(p.close_price) <> max(p.close_price)
) AS varianten;

COMMIT;
