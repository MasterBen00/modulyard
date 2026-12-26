-- Orders and invoices as files between programs, with large buyers.
CREATE TABLE sales.edi_partner (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    contact_id   uuid    NOT NULL,
    format       text    NOT NULL CHECK (format IN ('UBL', 'EDIFACT')),
    their_number text    NOT NULL,
    our_number   text    NOT NULL,
    our_tax_number text,
    zero_tax     text    NOT NULL CHECK (zero_tax IN ('Z', 'E', 'O')),
    channel      text    NOT NULL CHECK (channel IN ('SERVER', 'HAND')),
    invoices     boolean NOT NULL,
    active       boolean NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE UNIQUE INDEX ON sales.edi_partner (company_id, lower(their_number));
CALL platform.make_record_table('sales.edi_partner');
CALL platform.protect_company_table('sales.edi_partner');

-- part: which message of the file, as one file may hold several orders.
CREATE TABLE sales.edi_message (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    direction  text        NOT NULL CHECK (direction IN ('IN', 'OUT')),
    state      text        NOT NULL CHECK (state IN ('WAITING', 'DONE', 'READY', 'FAILED')),
    problem    text,
    partner_id uuid,
    reference  text,
    order_id   uuid,
    invoice_id uuid,
    part       integer     NOT NULL DEFAULT 1,
    content    text        NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, partner_id) REFERENCES sales.edi_partner (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE INDEX ON sales.edi_message (company_id, partner_id, reference);
CALL platform.make_record_table('sales.edi_message');
CALL platform.protect_company_table('sales.edi_message');

-- Looks into the folder every few minutes. The newest token wins, so there is never more than one such row of jobs.
CREATE TABLE sales.edi_clock (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    token      uuid NOT NULL
);
CALL platform.protect_company_table('sales.edi_clock');
