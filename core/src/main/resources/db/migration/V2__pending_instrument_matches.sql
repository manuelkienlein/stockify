-- A missing instrument can arrive after the upload, by sync, CSV or manual entry.
-- Only explicit approvals are stored. ImportCatalog checks the original input
-- again when the user confirms the remaining bookings.
CREATE VIEW pending_instrument_match AS
SELECT m.import_id, m.broker_id, m.isin, m.name, b.source,
       CASE
           WHEN m.resolved_id IS NOT NULL THEN true
           -- An existing ID pointing at a different ISIN requires review.
           WHEN m.isin IS NOT NULL THEN
               by_isin.id IS NOT NULL AND (by_id.isin IS NULL OR by_id.isin=m.isin)
           WHEN approved.instrument_id IS NOT NULL THEN true
           WHEN declared.item IS NULL THEN by_id.id IS NOT NULL
           WHEN by_id.isin IS NULL AND by_id.kind=declared.item->>'kind'
                AND upper(by_id.symbol)=upper(declared.item->>'symbol')
                AND (by_id.kind='CRYPTO' OR currency_code(by_id.currency_id)=declared.item->>'currency')
               THEN true
           WHEN declared.item->>'kind'='CRYPTO' THEN (
               SELECT count(*)=1 FROM instrument coin
               WHERE coin.kind='CRYPTO' AND coin.isin IS NULL
                 AND upper(coin.symbol)=upper(declared.item->>'symbol')
           )
           ELSE false
       END AS matched
FROM import_batch b
JOIN import_instrument_match m ON m.import_id=b.id
LEFT JOIN instrument by_isin ON by_isin.isin=m.isin
LEFT JOIN instrument by_id ON by_id.id=m.broker_id
LEFT JOIN instrument_broker_alias approved
    ON approved.source=b.source AND approved.broker_id=m.broker_id AND approved.broker_name=m.name
LEFT JOIN LATERAL (
    -- Only identifiers without an ISIN need the original kind and symbol.
    SELECT item FROM jsonb_array_elements(b.pending_payload->'instruments') AS d(item)
    WHERE m.isin IS NULL AND m.resolved_id IS NULL AND item->>'id'=m.broker_id
    LIMIT 1
) declared ON true
WHERE b.status='PENDING';
