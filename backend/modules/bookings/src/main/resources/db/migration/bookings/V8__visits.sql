-- Several services booked together, one after the other.
ALTER TABLE bookings.booking ADD COLUMN visit text;
CREATE INDEX ON bookings.booking (company_id, visit) WHERE visit IS NOT NULL;
