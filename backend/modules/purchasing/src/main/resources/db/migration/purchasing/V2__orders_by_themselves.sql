-- Who gets the draft orders that are made each morning for what runs low. Empty: nobody, and nothing is made.
ALTER TABLE purchasing.settings ADD COLUMN morning_orders_for uuid REFERENCES platform.app_user;
