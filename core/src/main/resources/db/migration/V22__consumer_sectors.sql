-- Promote labels registered by resolve_sector without changing instrument references.
-- Leave independently assigned codes and ambiguous pairs intact for manual review.
DO $$
DECLARE
    item record;
BEGIN
    FOR item IN SELECT * FROM (VALUES
        ('CONSUMER_DISCRETIONARY', 'Zyklischer Konsum'),
        ('CONSUMER_STAPLES', 'Nichtzyklischer Konsum')
    ) AS sectors(code, name) LOOP
        UPDATE sector SET code=item.code
        WHERE name=item.name AND code='CUSTOM_' || upper(md5(item.name))
          AND NOT EXISTS (SELECT FROM sector WHERE code=item.code);

        UPDATE sector SET name=item.name
        WHERE code=item.code AND name=item.code
          AND NOT EXISTS (SELECT FROM sector WHERE name=item.name);

        INSERT INTO sector(code,name) VALUES(item.code,item.name) ON CONFLICT DO NOTHING;
    END LOOP;
END $$;
