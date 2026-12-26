-- Money for an order from elsewhere, such as the online store, goes into the drawer like a deposit.
ALTER TABLE pos.deposit ALTER COLUMN layaway_id DROP NOT NULL,
    ADD COLUMN order_type text, ADD COLUMN order_id uuid, ADD COLUMN order_number text,
    ADD CONSTRAINT deposit_for_check CHECK ((layaway_id IS NULL) = (order_id IS NOT NULL) AND (order_id IS NULL) = (order_type IS NULL));
