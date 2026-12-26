-- For one of the unit the item is counted in.
ALTER TABLE catalogue.item ADD COLUMN weight numeric CHECK (weight >= 0), ADD COLUMN volume numeric CHECK (volume >= 0);
COMMENT ON COLUMN catalogue.item.weight IS 'kilograms';
COMMENT ON COLUMN catalogue.item.volume IS 'litres';
