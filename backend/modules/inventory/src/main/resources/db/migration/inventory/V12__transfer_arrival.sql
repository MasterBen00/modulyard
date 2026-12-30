ALTER TABLE inventory.transfer ADD COLUMN expected_on date, ADD COLUMN usable_only boolean NOT NULL DEFAULT false;
