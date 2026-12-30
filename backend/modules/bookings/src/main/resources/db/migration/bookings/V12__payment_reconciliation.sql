ALTER TABLE bookings.payment ADD COLUMN request_id uuid;
CREATE UNIQUE INDEX ON bookings.payment (company_id, booking_id, request_id) WHERE request_id IS NOT NULL;
