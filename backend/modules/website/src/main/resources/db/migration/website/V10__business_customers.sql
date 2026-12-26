-- Business customers: who may buy, at which prices, and who may pay by invoice.
CREATE TABLE website.buyer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    business   text    NOT NULL CHECK (btrim(business) <> ''),
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    email      text    NOT NULL,
    phone      text,
    tax_number text,
    message    text,
    state      text    NOT NULL CHECK (state IN ('WAITING', 'APPROVED', 'STOPPED')),
    contact_id uuid,
    on_account boolean NOT NULL DEFAULT false,
    most       numeric CHECK (most > 0),
    date       date    NOT NULL,
    CHECK (state <> 'APPROVED' OR contact_id IS NOT NULL),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('website.buyer');
CALL platform.protect_company_table('website.buyer');
CREATE UNIQUE INDEX buyer_email ON website.buyer (company_id, lower(email)) WHERE archived_at IS NULL;
ALTER TABLE website.site ADD COLUMN trade text NOT NULL DEFAULT 'NO' CHECK (trade IN ('NO', 'ALSO', 'ONLY'));
ALTER TABLE website.cart ADD COLUMN reference text;
ALTER TABLE website.store_order ADD COLUMN reference text, DROP CONSTRAINT store_order_pay_check, ADD CONSTRAINT store_order_pay_check CHECK (pay IN ('CASH', 'BANK', 'TEST', 'ACCOUNT'));
