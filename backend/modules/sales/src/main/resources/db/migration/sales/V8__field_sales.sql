-- Sellers who go from shop to shop: which shops on which day, and what came of each visit.
CREATE TABLE sales.round (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    member_id   uuid    NOT NULL REFERENCES platform.app_user,
    weekday     text    NOT NULL CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    every_weeks integer NOT NULL DEFAULT 1 CHECK (every_weeks BETWEEN 1 AND 12),
    starts_on   date    NOT NULL,
    ends_on     date,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on)
);
CALL platform.make_record_table('sales.round');
CALL platform.protect_company_table('sales.round');
CREATE TABLE sales.round_stop (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    contact_id uuid    NOT NULL,
    note       text,
    UNIQUE (company_id, parent_id, contact_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.round (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('sales.round_stop');
CREATE TABLE sales.visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    contact_id uuid        NOT NULL,
    member_id  uuid        NOT NULL REFERENCES platform.app_user,
    round_id   uuid,
    date       date        NOT NULL,
    at         timestamptz NOT NULL,
    result     text        NOT NULL CHECK (result IN ('ORDER', 'NO_ORDER', 'CLOSED', 'NOT_THERE')),
    note       text,
    order_id   uuid,
    phone_key  uuid,
    UNIQUE (company_id, id),
    CHECK (order_id IS NULL OR result = 'ORDER'),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, round_id) REFERENCES sales.round (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id)
);
CALL platform.make_record_table('sales.visit');
CALL platform.protect_company_table('sales.visit');
CREATE UNIQUE INDEX visit_from_a_phone_counts_once ON sales.visit (company_id, member_id, phone_key) WHERE phone_key IS NOT NULL;
CREATE INDEX ON sales.visit (company_id, date);
CREATE INDEX ON sales.visit (company_id, contact_id);
