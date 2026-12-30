-- Also tell customers by text message, for companies that connected such a service.
ALTER TABLE bookings.settings ADD COLUMN text_customers boolean NOT NULL DEFAULT false;
