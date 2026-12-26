-- A line may take something off, such as a deposit paid earlier. Totals checks which lines may do that.
ALTER TABLE accounting.invoice_line DROP CONSTRAINT invoice_line_price_check;
ALTER TABLE accounting.bill_line DROP CONSTRAINT bill_line_price_check;
