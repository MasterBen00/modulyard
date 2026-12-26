-- Gift cards are sold and used in the online store too.
ALTER TABLE pos.gift_move ALTER COLUMN sale_id DROP NOT NULL, ADD COLUMN note text, ADD CHECK (sale_id IS NOT NULL OR note IS NOT NULL);
