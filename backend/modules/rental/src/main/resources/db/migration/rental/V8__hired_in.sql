-- Items hired from another company when our own are not enough. They can be rented on only while they are here.
CREATE TABLE rental.hired_in (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    supplier_id  uuid    NOT NULL,
    item_id      uuid    NOT NULL,
    quantity     integer NOT NULL CHECK (quantity BETWEEN 1 AND 1000),
    starts_on    date    NOT NULL,
    ends_on      date    NOT NULL,
    cost         numeric CHECK (cost >= 0),
    reference    text,
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'AGREED', 'RETURNED', 'CANCELLED')),
    returned_on  date,
    note         text,
    -- What was made for it, to undo it later.
    units        uuid[]  NOT NULL DEFAULT '{}',
    blocks       uuid[]  NOT NULL DEFAULT '{}',
    after_blocks uuid[]  NOT NULL DEFAULT '{}',
    cost_id      uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    CHECK ((state = 'RETURNED') = (returned_on IS NOT NULL)),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, cost_id) REFERENCES rental.upkeep (company_id, id)
);
CALL platform.make_record_table('rental.hired_in');
CALL platform.protect_company_table('rental.hired_in');
CREATE INDEX ON rental.hired_in (company_id, item_id);
CREATE INDEX ON rental.hired_in (company_id, ends_on) WHERE state = 'AGREED';
