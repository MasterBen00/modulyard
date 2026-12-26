-- What was agreed with a supplier for a longer time, and when parts of it should come.
CREATE TABLE purchasing.agreement (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    contact_id   uuid    NOT NULL,
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'ENDED')),
    starts_on    date    NOT NULL,
    ends_on      date    NOT NULL CHECK (ends_on >= starts_on),
    days_before  integer NOT NULL DEFAULT 7 CHECK (days_before BETWEEN 0 AND 365),
    person_id    uuid    REFERENCES platform.app_user,
    warehouse_id uuid,
    terms        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.agreement_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    price      numeric NOT NULL CHECK (price >= 0),
    UNIQUE (company_id, parent_id, item_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.agreement (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE purchasing.agreement_release (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    order_id   uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.agreement (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES purchasing.purchase_order (company_id, id)
);
ALTER TABLE purchasing.purchase_order ADD COLUMN agreement_id uuid, ADD FOREIGN KEY (company_id, agreement_id) REFERENCES purchasing.agreement (company_id, id);
CREATE INDEX ON purchasing.purchase_order (company_id, agreement_id) WHERE agreement_id IS NOT NULL;
CREATE INDEX ON purchasing.agreement_line (company_id, parent_id);
CREATE INDEX ON purchasing.agreement_release (company_id, parent_id);
CALL platform.make_record_table('purchasing.agreement');
CALL platform.protect_company_table('purchasing.agreement');
CALL platform.protect_company_table('purchasing.agreement_line');
CALL platform.protect_company_table('purchasing.agreement_release');
