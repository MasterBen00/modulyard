-- What a customer pays to keep an item, and how much of the rent counts for it.
ALTER TABLE rental.item ADD COLUMN buy_price numeric CHECK (buy_price > 0);
ALTER TABLE rental.item ADD COLUMN rent_counts numeric CHECK (rent_counts BETWEEN 0 AND 100);
ALTER TABLE rental.item ADD CONSTRAINT item_rent_counts_with_price CHECK (rent_counts IS NULL OR buy_price IS NOT NULL);
ALTER TABLE rental.charge DROP CONSTRAINT charge_kind_check;
ALTER TABLE rental.charge ADD CONSTRAINT charge_kind_check CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'METER', 'FUEL', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER', 'COVER', 'OPERATOR', 'BUY'));
