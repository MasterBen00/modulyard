-- What somebody pays who does not come. It counts only for a booking whose customer agreed to that amount.
ALTER TABLE bookings.cancel_rule ADD COLUMN no_show_fee numeric CHECK (no_show_fee > 0);
ALTER TABLE bookings.booking ADD COLUMN no_show_fee numeric CHECK (no_show_fee >= 0), ADD COLUMN agreed_at timestamptz, ADD CHECK (no_show_fee IS NULL OR agreed_at IS NOT NULL);
