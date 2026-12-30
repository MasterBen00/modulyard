ALTER TABLE helpdesk.repair ADD COLUMN invoice_id uuid,
    ADD COLUMN warehouse_id uuid,
    ADD COLUMN delivery_id uuid,
    ADD FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id);
ALTER TABLE helpdesk.repair_line ADD COLUMN item_id uuid, ADD COLUMN lots text[],
    ADD FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id);
