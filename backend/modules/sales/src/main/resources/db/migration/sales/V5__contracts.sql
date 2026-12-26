-- What was agreed with a customer for a longer time, and when parts of it should come.
CREATE TABLE sales.contract (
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
CREATE TABLE sales.contract_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    price      numeric NOT NULL CHECK (price >= 0),
    UNIQUE (company_id, parent_id, item_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.contract (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE sales.contract_release (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    order_id   uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.contract (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id)
);
ALTER TABLE sales.sales_order ADD COLUMN contract_id uuid, ADD FOREIGN KEY (company_id, contract_id) REFERENCES sales.contract (company_id, id);
CREATE INDEX ON sales.sales_order (company_id, contract_id) WHERE contract_id IS NOT NULL;
CREATE INDEX ON sales.contract_line (company_id, parent_id);
CREATE INDEX ON sales.contract_release (company_id, parent_id);
CALL platform.make_record_table('sales.contract');
CALL platform.protect_company_table('sales.contract');
CALL platform.protect_company_table('sales.contract_line');
CALL platform.protect_company_table('sales.contract_release');
