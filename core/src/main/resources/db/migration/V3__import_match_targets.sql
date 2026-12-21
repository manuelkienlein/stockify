-- Expose the exact target behind the pending count. Only confirmed matches
-- are fixed. Re-evaluate the rest against the current catalog on every read.
CREATE OR REPLACE VIEW pending_instrument_match AS
WITH targets AS (
    SELECT m.import_id, m.broker_id, m.isin, m.name, b.source,
           CASE
               WHEN m.resolved_id IS NOT NULL THEN m.resolved_id
               WHEN m.isin IS NOT NULL THEN
                   CASE WHEN by_id.isin IS NULL OR by_id.isin=m.isin THEN by_isin.id END
               WHEN approved.instrument_id IS NOT NULL THEN approved.instrument_id
               WHEN declared.item IS NULL THEN by_id.id
               WHEN by_id.isin IS NULL AND by_id.kind=declared.item->>'kind'
                    AND upper(by_id.symbol)=upper(declared.item->>'symbol')
                    AND (by_id.kind='CRYPTO' OR currency_code(by_id.currency_id)=declared.item->>'currency')
                   THEN by_id.id
               WHEN declared.item->>'kind'='CRYPTO' THEN (
                   SELECT min(coin.id) FROM instrument coin
                   WHERE coin.kind='CRYPTO' AND coin.isin IS NULL
                     AND upper(coin.symbol)=upper(declared.item->>'symbol')
                   HAVING count(*)=1
               )
           END AS matched_id,
           m.resolved_id IS NOT NULL OR (m.isin IS NULL AND approved.instrument_id IS NOT NULL) AS confirmed
    FROM import_batch b
    JOIN import_instrument_match m ON m.import_id=b.id
    LEFT JOIN instrument by_isin ON by_isin.isin=m.isin
    LEFT JOIN instrument by_id ON by_id.id=m.broker_id
    LEFT JOIN instrument_broker_alias approved
        ON approved.source=b.source AND approved.broker_id=m.broker_id AND approved.broker_name=m.name
    LEFT JOIN LATERAL (
        SELECT item FROM jsonb_array_elements(b.pending_payload->'instruments') AS d(item)
        WHERE m.isin IS NULL AND m.resolved_id IS NULL AND item->>'id'=m.broker_id
        LIMIT 1
    ) declared ON true
    WHERE b.status='PENDING'
)
SELECT import_id, broker_id, isin, name, source, matched_id IS NOT NULL AS matched, matched_id, confirmed
FROM targets;
