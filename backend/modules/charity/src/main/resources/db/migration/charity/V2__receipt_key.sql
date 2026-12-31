-- The link in our mails opens the receipt with the name and the address. Who fills in the form gets another key,
-- because anybody can type the email address of somebody else. Links that were sent before go on working.
ALTER TABLE charity.gift RENAME COLUMN key TO receipt_key;
ALTER TABLE charity.gift ADD COLUMN key uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE charity.gift ADD UNIQUE (company_id, key);
