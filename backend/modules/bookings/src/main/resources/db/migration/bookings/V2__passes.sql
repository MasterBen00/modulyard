-- Visits that are paid ahead, such as ten classes or a month of the gym.
CREATE TABLE bookings.pass_type (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    price      numeric NOT NULL CHECK (price >= 0),
    visits     integer CHECK (visits BETWEEN 1 AND 10000), -- empty: as often as they like
    days       integer NOT NULL CHECK (days BETWEEN 1 AND 3660),
    item_id    uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE bookings.pass_service (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    service_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.pass_type (company_id, id),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id)
);
CREATE INDEX ON bookings.pass_service (company_id, parent_id);
CREATE TABLE bookings.pass (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL,
    state      text    NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'CANCELLED')),
    type_id    uuid    NOT NULL,
    contact_id uuid    NOT NULL,
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    price      numeric NOT NULL CHECK (price >= 0),
    visits     integer CHECK (visits >= 1),
    used       integer NOT NULL DEFAULT 0 CHECK (used >= 0),
    invoice_id uuid,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    CONSTRAINT never_more_visits_than_were_bought CHECK (visits IS NULL OR used <= visits),
    FOREIGN KEY (company_id, type_id) REFERENCES bookings.pass_type (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE INDEX ON bookings.pass (company_id, contact_id);
CALL platform.make_record_table('bookings.pass_type');
CALL platform.make_record_table('bookings.pass');
CALL platform.protect_company_table('bookings.pass_type');
CALL platform.protect_company_table('bookings.pass_service');
CALL platform.protect_company_table('bookings.pass');
-- The price it had before the pass paid for it comes back when the pass is taken off.
ALTER TABLE bookings.booking ADD COLUMN pass_id uuid, ADD COLUMN pass_visits integer NOT NULL DEFAULT 0, ADD COLUMN price_before numeric, ADD COLUMN deposit_before numeric,
    ADD FOREIGN KEY (company_id, pass_id) REFERENCES bookings.pass (company_id, id), ADD CHECK (pass_id IS NULL OR pass_visits > 0);
CREATE INDEX ON bookings.booking (company_id, pass_id) WHERE pass_id IS NOT NULL;
