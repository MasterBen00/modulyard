-- A senior may cost more than a junior, and a large room more than a small one.
ALTER TABLE bookings.resource ADD COLUMN percent numeric CHECK (percent BETWEEN -100 AND 500);
