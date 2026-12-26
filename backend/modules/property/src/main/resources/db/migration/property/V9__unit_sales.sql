-- Units that are sold, often before they are built, and paid in parts.
CREATE TABLE property.sale (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    unit_id      uuid    NOT NULL,
    contact_id   uuid    NOT NULL,
    price        numeric NOT NULL CHECK (price > 0),
    tax_group_id uuid,
    sold_on      date    NOT NULL,
    handover_on  date,
    down         numeric CHECK (down >= 0),
    parts        integer CHECK (parts BETWEEN 1 AND 240),
    every_months integer CHECK (every_months BETWEEN 1 AND 12),
    bill_ahead   integer NOT NULL DEFAULT 14 CHECK (bill_ahead BETWEEN 0 AND 90),
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'BOOKED', 'HANDED_OVER', 'CANCELLED')),
    ended_on     date,
    kept         numeric CHECK (kept >= 0),
    entry_id     uuid,
    note         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.make_record_table('property.sale');
CALL platform.protect_company_table('property.sale');
-- A unit is promised to one buyer at a time.
CREATE UNIQUE INDEX sale_one_buyer ON property.sale (company_id, unit_id) WHERE state = 'BOOKED';
CREATE TABLE property.sale_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    due_on     date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    invoice_id uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.sale (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CALL platform.protect_company_table('property.sale_part');
CREATE INDEX ON property.sale_part (company_id, parent_id, position);
CREATE INDEX ON property.sale_part (company_id, due_on) WHERE invoice_id IS NULL;
