-- Tax that counts when the money moves, not when the invoice is written (cash accounting).
ALTER TABLE accounting.settings ADD COLUMN tax_by_payment boolean NOT NULL DEFAULT false;
ALTER TABLE accounting.tax_return ADD COLUMN basis text NOT NULL DEFAULT 'DOCUMENT' CHECK (basis IN ('DOCUMENT', 'PAYMENT'));

-- A return may now count a part of a document. The parts of one document add up to 1 once it is paid, and go down again when a payment is taken back.
ALTER TABLE accounting.tax_return_entry ADD COLUMN share numeric NOT NULL DEFAULT 1;
ALTER TABLE accounting.tax_return_entry DROP CONSTRAINT tax_return_entry_pkey, ADD PRIMARY KEY (company_id, entry_id, return_id);

-- How much of an entry was paid up to a day, from 0 to 1. One that nobody owes anything for, such as a sale in cash, is paid at once.
CREATE FUNCTION accounting.paid_share(entry uuid, day date) RETURNS numeric LANGUAGE sql STABLE AS $$
    SELECT coalesce((
        SELECT CASE WHEN paid.amount >= i.amount THEN 1 ELSE round(paid.amount / i.amount, 12) END
          FROM (SELECT sum(o.amount) AS amount FROM accounting.open_item o WHERE o.entry_id = entry) i,
               (SELECT coalesce(sum(CASE WHEN s.owed_id = o.id THEN s.amount ELSE coalesce(s.paid_amount, s.amount) END), 0) AS amount
                  FROM accounting.open_item o JOIN accounting.settlement s ON o.id IN (s.owed_id, s.paid_id)
                 WHERE o.entry_id = entry AND s.undone_at IS NULL AND s.date <= day) paid
         WHERE i.amount IS NOT NULL), 1)
$$;
CREATE INDEX IF NOT EXISTS open_item_entry ON accounting.open_item (company_id, entry_id);

-- Spread by the days in each month instead of equal parts, for a service that starts in the middle of a month.
ALTER TABLE accounting.spread ADD COLUMN by_days boolean NOT NULL DEFAULT false;
