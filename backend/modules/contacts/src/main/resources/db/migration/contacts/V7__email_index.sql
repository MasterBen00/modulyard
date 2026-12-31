-- Bookings, orders of the shop and incoming mail all look for the contact with an address.
CREATE INDEX contact_company_id_lower_email_idx ON contacts.contact (company_id, lower(email)) WHERE email IS NOT NULL;
