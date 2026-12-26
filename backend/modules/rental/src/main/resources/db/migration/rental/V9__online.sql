-- Customers choose days and things on a public page. They get a quote by email, and accepting it keeps the place.
ALTER TABLE rental.settings ADD COLUMN online boolean NOT NULL DEFAULT false, ADD COLUMN online_note text CHECK (length(online_note) <= 2000);
ALTER TABLE rental.item ADD COLUMN online boolean NOT NULL DEFAULT false;
