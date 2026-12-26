-- Forms for tax returns, the returns themselves, and certificates of withheld tax.
CREATE TABLE accounting.tax_form (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    source     text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('accounting.tax_form');
CALL platform.protect_company_table('accounting.tax_form');
CREATE TABLE accounting.tax_form_line (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    code         text    NOT NULL,
    title        text    NOT NULL,
    figure       text    NOT NULL CHECK (figure IN ('SALES_BASE', 'SALES_TAX', 'PURCHASE_BASE', 'PURCHASE_TAX', 'PURCHASE_COST', 'SUM', 'APART', 'TYPED')),
    tax_group_id uuid,
    boxes        text,
    whole        boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.tax_form (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE INDEX ON accounting.tax_form_line (company_id, parent_id);
CALL platform.protect_company_table('accounting.tax_form_line');

CREATE TABLE accounting.tax_return (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    form_id    uuid NOT NULL,
    starts_on  date NOT NULL,
    ends_on    date NOT NULL,
    due_on     date,
    state      text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'FILED')),
    filed_on   date,
    reference  text,
    late       integer NOT NULL DEFAULT 0,
    note       text,
    entry_id   uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, form_id) REFERENCES accounting.tax_form (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.make_record_table('accounting.tax_return');
CALL platform.protect_company_table('accounting.tax_return');
CREATE TABLE accounting.tax_return_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    code       text    NOT NULL,
    title      text    NOT NULL,
    how        text,
    amount     numeric NOT NULL DEFAULT 0,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.tax_return (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.tax_return_line (company_id, parent_id);
CALL platform.protect_company_table('accounting.tax_return_line');

-- What a filed return counted. Each entry is in one return only.
CREATE TABLE accounting.tax_return_entry (
    company_id uuid NOT NULL REFERENCES platform.company,
    entry_id   uuid NOT NULL,
    return_id  uuid NOT NULL,
    PRIMARY KEY (company_id, entry_id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, return_id) REFERENCES accounting.tax_return (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.tax_return_entry (company_id, return_id);
CALL platform.protect_company_table('accounting.tax_return_entry');

CREATE TABLE accounting.withholding_certificate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    side       text NOT NULL DEFAULT 'GIVEN' CHECK (side IN ('GIVEN', 'RECEIVED')),
    contact_id uuid NOT NULL,
    starts_on  date NOT NULL,
    ends_on    date NOT NULL,
    state      text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ISSUED')),
    issued_on  date,
    paid_on    date,
    paid_with  text,
    reference  text,
    whole      numeric NOT NULL DEFAULT 0,
    withheld   numeric NOT NULL DEFAULT 0,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('accounting.withholding_certificate');
CALL platform.protect_company_table('accounting.withholding_certificate');
CREATE TABLE accounting.withholding_certificate_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    payment    text    NOT NULL,
    kind       text,
    whole      numeric NOT NULL,
    percent    numeric,
    withheld   numeric NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.withholding_certificate (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.withholding_certificate_line (company_id, parent_id);
CREATE INDEX ON accounting.withholding_certificate_line (company_id, payment);
CALL platform.protect_company_table('accounting.withholding_certificate_line');
