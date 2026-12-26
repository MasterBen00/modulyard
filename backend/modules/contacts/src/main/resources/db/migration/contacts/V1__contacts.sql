CALL platform.open_module_schema('contacts');

CREATE TABLE contacts.contact (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL CHECK (btrim(name) <> ''),
    kind            text    NOT NULL CHECK (kind IN ('PERSON', 'ORGANISATION')),
    organisation_id uuid,
    job_title       text,
    customer        boolean NOT NULL DEFAULT false,
    supplier        boolean NOT NULL DEFAULT false,
    employee        boolean NOT NULL DEFAULT false,
    email           text,
    phone           text,
    tags            text[],
    tax_number      text,
    currency_code   text    CHECK (currency_code ~ '^[A-Z]{3}$'),
    payment_days    integer CHECK (payment_days BETWEEN 0 AND 3650),
    credit_limit    numeric CHECK (credit_limit >= 0),
    blocked         boolean NOT NULL DEFAULT false,
    block_reason    text,
    notes           text,
    merged_into_id  uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, organisation_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, merged_into_id) REFERENCES contacts.contact (company_id, id),
    CHECK (organisation_id <> id),
    CHECK (NOT blocked OR block_reason IS NOT NULL)
);
CALL platform.make_record_table('contacts.contact');
CALL platform.protect_company_table('contacts.contact');
CREATE INDEX ON contacts.contact USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON contacts.contact USING gin (email platform.gin_trgm_ops);
CREATE INDEX ON contacts.contact USING gin (phone platform.gin_trgm_ops);
CREATE INDEX ON contacts.contact USING gin (tags);
CREATE INDEX ON contacts.contact (company_id, organisation_id);

CREATE TABLE contacts.channel (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('PHONE', 'EMAIL', 'WEBSITE', 'OTHER')),
    value      text    NOT NULL,
    purpose    text,
    FOREIGN KEY (company_id, parent_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('contacts.channel');
CREATE INDEX ON contacts.channel (company_id, parent_id);

CREATE TABLE contacts.address (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    purpose      text    NOT NULL CHECK (purpose IN ('BILLING', 'DELIVERY', 'OFFICE', 'HOME', 'OTHER')),
    line1        text    NOT NULL,
    line2        text,
    city         text,
    upazila      text,
    district     text,
    division     text,
    postcode     text,
    country_code text    CHECK (country_code ~ '^[A-Z]{2}$'),
    FOREIGN KEY (company_id, parent_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('contacts.address');
CREATE INDEX ON contacts.address (company_id, parent_id);
