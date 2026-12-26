-- Which batch or serial numbers a customer took home or brought back.
ALTER TABLE pos.sale_line ADD COLUMN lots text[];
