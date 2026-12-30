-- Goods that fail the check on arrival can go straight back to whoever sent them.
ALTER TABLE manufacturing.quality_check
    ADD COLUMN receipt_id uuid,
    ADD COLUMN returned   numeric NOT NULL DEFAULT 0 CHECK (returned >= 0),
    ADD FOREIGN KEY (company_id, receipt_id) REFERENCES inventory.receipt (company_id, id),
    DROP CONSTRAINT quality_check_check,
    ADD CONSTRAINT everything_decided CHECK (state = 'WAITING' OR accepted + reworked + scrapped + returned = quantity);
UPDATE manufacturing.quality_check q SET receipt_id = r.id
  FROM inventory.receipt r
 WHERE q.moment = 'RECEIPT' AND q.state = 'WAITING' AND r.company_id = q.company_id AND r.number = q.source AND r.kind = 'SUPPLIER' AND r.contact_id IS NOT NULL;
