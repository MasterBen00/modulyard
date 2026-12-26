-- A public page where a company asks to become a supplier. Somebody here decides.
CREATE TABLE purchasing.signup_page (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    active     boolean NOT NULL DEFAULT false,
    intro      text CHECK (length(intro) <= 2000),
    -- Who hears about a new one.
    tell_id    uuid REFERENCES platform.app_user,
    -- Kinds of papers every new supplier has to show before the first order.
    papers     text[] NOT NULL DEFAULT '{}' CHECK (papers <@ ARRAY['REGISTRATION', 'TAX', 'LICENCE', 'INSURANCE', 'QUALITY', 'BANK', 'CONDUCT'])
);
CALL platform.protect_company_table('purchasing.signup_page');
CREATE TABLE purchasing.application (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    person     text NOT NULL,
    email      text NOT NULL,
    phone      text,
    tax_number text,
    website    text,
    address    text,
    city       text,
    offers     text NOT NULL,
    state      text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'ACCEPTED', 'REFUSED')),
    contact_id uuid,
    answer     text,
    decided_by uuid REFERENCES platform.app_user,
    decided_on date,
    UNIQUE (company_id, id),
    CHECK ((state = 'NEW') = (decided_on IS NULL)),
    CHECK (state <> 'ACCEPTED' OR contact_id IS NOT NULL),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('purchasing.application');
CALL platform.protect_company_table('purchasing.application');
CREATE INDEX ON purchasing.application (company_id, lower(email)) WHERE state = 'NEW';
