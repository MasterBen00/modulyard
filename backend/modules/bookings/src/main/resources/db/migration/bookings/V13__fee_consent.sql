ALTER TABLE bookings.hold ADD COLUMN quoted_fee numeric CHECK (quoted_fee > 0);
ALTER TABLE bookings.booking ADD COLUMN fee_waived_at timestamptz;
