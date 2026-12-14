-- One-time conversion of generated CSV IDs only. Broker and user references
-- are opaque. Preserve pending rows in order and never change the original file.
CREATE FUNCTION migrate_csv_reference(ref text, day date, booked timestamptz, kind text,
    asset text, units numeric, price numeric, gross numeric, charge numeric)
RETURNS text LANGUAGE sql STABLE AS $$
    SELECT CASE
        WHEN booked IS NULL AND ref LIKE 'csv:v2:%' THEN split_part(ref, ':', 4)
        ELSE encode(sha256(convert_to(array_to_json(ARRAY[
            to_char(day, 'YYYY-MM-DD'),
            coalesce(to_char(booked AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), ''),
            CASE WHEN kind='TAX_REFUND' THEN 'taxRefund' ELSE lower(kind) END,
            coalesce(asset, ''), coalesce(trim_scale(units)::text, ''), coalesce(trim_scale(price)::text, ''),
            trim_scale(gross)::text, trim_scale(charge)::text
        ])::text, 'UTF8')), 'hex')
    END
$$;

-- Process each pending file independently. Preserve existing exact ordinals
-- unless two timestamp spellings now describe the same UTC instant. Older,
-- lossy hashes may instead need a fresh count per distinct decimal value.
WITH hashes AS (
    SELECT id,portfolio_id,NULL::uuid AS pending_id,sequence AS pos,voided_at IS NULL AS active,
           external_reference AS ref, migrate_csv_reference(external_reference,booking_date,booked_at,
               type,instrument_id,quantity,unit_price,amount,fee) AS hash
    FROM ledger_entry
    WHERE source='CSV' AND external_reference ~ '^csv:(v2:[0-9a-f]{64}:)?[0-9a-f]{64}:[1-9][0-9]*$'
    UNION ALL
    SELECT NULL::uuid,b.portfolio_id,b.id,pos,true,t->>'externalReference',
           migrate_csv_reference(t->>'externalReference',(t->>'date')::date,(t->>'timestamp')::timestamptz,
               t->>'type',t->>'instrumentId',(t->>'quantity')::numeric,(t->>'unitPrice')::numeric,
               (t->>'amount')::numeric,(t->>'fee')::numeric)
    FROM import_batch b
    CROSS JOIN LATERAL jsonb_array_elements(b.pending_payload->'transactions') WITH ORDINALITY AS items(t,pos)
    WHERE b.source='CSV' AND b.status='PENDING'
      AND t->>'externalReference' ~ '^csv:(v2:[0-9a-f]{64}:)?[0-9a-f]{64}:[1-9][0-9]*$'
), numbered AS (
    SELECT id,pending_id,pos,'csv:sha256:'||hash||':'||
        CASE WHEN ref LIKE 'csv:v2:%' AND min(split_part(ref,':',4)) OVER same_value
                                         = max(split_part(ref,':',4)) OVER same_value
             THEN split_part(ref,':',5)
             ELSE row_number() OVER (same_value ORDER BY pos)::text
        END AS new_ref
    FROM hashes
    WINDOW same_value AS (PARTITION BY portfolio_id,pending_id,active,hash)
), migrated AS (
    UPDATE ledger_entry e SET external_reference=n.new_ref FROM numbered n WHERE e.id=n.id
)
UPDATE import_batch b SET pending_payload=jsonb_set(pending_payload,'{transactions}',(
    SELECT jsonb_agg(CASE WHEN n.new_ref IS NULL THEN t
        ELSE jsonb_set(t,'{externalReference}',to_jsonb(n.new_ref)) END ORDER BY items.pos)
    FROM jsonb_array_elements(b.pending_payload->'transactions') WITH ORDINALITY AS items(t,pos)
    LEFT JOIN numbered n ON n.pending_id=b.id AND n.pos=items.pos
))
WHERE b.id IN (SELECT pending_id FROM numbered WHERE pending_id IS NOT NULL);

DROP FUNCTION migrate_csv_reference(text,date,timestamptz,text,text,numeric,numeric,numeric,numeric);
