-- Cash that drivers collect for our own sales pays the invoice when the handover is posted.
ALTER TABLE delivery.deposit_allocation ADD COLUMN receipt_id uuid,
    ADD FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id);
ALTER TABLE delivery.handover ADD COLUMN booked_on date;
UPDATE delivery.handover h SET booked_on = e.date FROM accounting.entry e WHERE e.id = h.entry_id;
-- Until now somebody wrote these payments on the invoices by hand, so they must not be booked again.
ALTER TABLE delivery.job ADD COLUMN cash_by_hand boolean NOT NULL DEFAULT false;
UPDATE delivery.job SET cash_by_hand = true WHERE cash_collected > 0 AND merchant_id IS NULL;
