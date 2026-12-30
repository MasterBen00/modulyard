ALTER TABLE contacts.contact ADD COLUMN shared_credit boolean NOT NULL DEFAULT false,
    ADD CHECK (NOT shared_credit OR (kind = 'ORGANISATION' AND customer AND credit_limit IS NOT NULL));
