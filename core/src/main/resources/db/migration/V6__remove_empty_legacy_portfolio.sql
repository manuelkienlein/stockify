-- Remove the unclaimed seed from V2 on fresh installations. Keep portfolios with an owner or data.
DELETE FROM portfolio p
WHERE p.id = 'trade-republic'
  AND p.name = 'Trade Republic'
  AND p.owner_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM stockify_user u WHERE u.portfolio_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM ledger_entry l WHERE l.portfolio_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM import_batch i WHERE i.portfolio_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM watchlist_entry w WHERE w.portfolio_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM market_price m WHERE m.owner_id IS NULL AND m.source = 'MANUAL');
