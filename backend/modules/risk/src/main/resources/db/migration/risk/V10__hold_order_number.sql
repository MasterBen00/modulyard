-- The number of the held order, so people see it instead of the id.
ALTER TABLE risk.transaction_hold ADD COLUMN order_number text;
