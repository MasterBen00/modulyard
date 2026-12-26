-- When somebody in the waiting room was called in.
ALTER TABLE bookings.booking ADD COLUMN called_at timestamptz;
