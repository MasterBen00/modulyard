-- The store may name the first day the company's own drivers have room.
ALTER TABLE website.delivery_way ADD COLUMN by_drivers boolean NOT NULL DEFAULT false;
