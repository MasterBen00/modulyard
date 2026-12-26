-- Goods that wait for a quality check stay in a place of their own, where nobody can sell or use them.
ALTER TABLE inventory.location DROP CONSTRAINT location_kind_check;
ALTER TABLE inventory.location ADD CONSTRAINT location_kind_check CHECK (kind IN ('STORAGE', 'TRANSIT', 'HOLD'));
CREATE UNIQUE INDEX location_hold ON inventory.location (company_id, warehouse_id) WHERE kind = 'HOLD';

-- Stock can also be kept for something of another module, such as a production order.
ALTER TABLE inventory.reservation ALTER COLUMN delivery_id DROP NOT NULL, ADD COLUMN holder_type text, ADD COLUMN holder_id uuid, ADD COLUMN holder_number text,
    ADD CHECK (CASE WHEN delivery_id IS NULL THEN num_nonnulls(holder_type, holder_id, holder_number) = 3 ELSE num_nonnulls(holder_type, holder_id, holder_number) = 0 END);
CREATE INDEX ON inventory.reservation (company_id, holder_id) WHERE holder_id IS NOT NULL;

-- The real cost of something made is known when its order is finished. Then only the value changes.
ALTER TABLE inventory.move DROP CONSTRAINT move_quantity_check, ADD CONSTRAINT move_quantity_check CHECK (quantity > 0 OR quantity = 0 AND reason = 'Cost corrected');
