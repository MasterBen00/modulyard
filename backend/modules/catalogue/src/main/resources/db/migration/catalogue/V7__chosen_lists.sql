-- A price list that counts only where somebody chose it, such as for the tills of one shop.
ALTER TABLE catalogue.price_list ADD COLUMN chosen_only boolean NOT NULL DEFAULT false;
