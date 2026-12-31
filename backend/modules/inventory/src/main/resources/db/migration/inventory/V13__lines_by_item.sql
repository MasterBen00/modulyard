-- What is on the way and what is asked for is added up for each item, on the till and in every list of stock.
CREATE INDEX receipt_line_company_id_item_id_idx ON inventory.receipt_line (company_id, item_id);
CREATE INDEX delivery_line_company_id_item_id_idx ON inventory.delivery_line (company_id, item_id);
