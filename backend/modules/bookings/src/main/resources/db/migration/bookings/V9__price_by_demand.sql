-- Prices that follow how full a day is, or how long before someone books.
ALTER TABLE bookings.price_rule ADD COLUMN full_from integer, ADD COLUMN days_most integer, ADD COLUMN days_least integer;
-- What the customer was shown stays the price while the time is kept for them.
ALTER TABLE bookings.hold ADD COLUMN price numeric;
