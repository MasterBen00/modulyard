-- A long rental can be billed month by month, each month ahead.
ALTER TABLE rental.contract ADD COLUMN billed text NOT NULL DEFAULT 'ONCE' CHECK (billed IN ('ONCE', 'MONTHLY'));
-- Not on an invoice before this day. Empty means at once.
ALTER TABLE rental.charge ADD COLUMN due_on date;
CREATE INDEX ON rental.charge (company_id, due_on) WHERE bill_id IS NULL AND due_on IS NOT NULL;
