-- Tables, orders that stay open while people eat, and what the kitchen has to make.
CREATE TABLE pos.dining_table (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    area       text,
    seats      integer CHECK (seats BETWEEN 1 AND 1000),
    place      integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id)
);
CREATE TABLE pos.station (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    rest       boolean NOT NULL DEFAULT false, -- gets what no other station makes
    UNIQUE (company_id, id)
);
CREATE TABLE pos.station_category (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    category_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.station (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id)
);
CREATE INDEX ON pos.station_category (company_id, parent_id);
CALL platform.make_record_table('pos.dining_table');
CALL platform.make_record_table('pos.station');

CREATE TABLE pos.guest_order (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    table_id     uuid,
    name         text        NOT NULL, -- of the table, or who picks it up
    guests       integer     NOT NULL DEFAULT 1 CHECK (guests BETWEEN 1 AND 1000),
    state        text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'PAID', 'CLEARED')),
    version      integer     NOT NULL DEFAULT 1,
    note         text,
    opened_by_id uuid        NOT NULL,
    opened_at    timestamptz NOT NULL DEFAULT now(),
    closed_at    timestamptz,
    cleared_by_id uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id),
    FOREIGN KEY (company_id, opened_by_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, cleared_by_id) REFERENCES pos.cashier (company_id, id)
);
CREATE UNIQUE INDEX one_party_at_a_table ON pos.guest_order (company_id, table_id) WHERE state = 'OPEN';
CREATE INDEX ON pos.guest_order (company_id, opened_at);
CREATE TABLE pos.guest_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    order_id   uuid    NOT NULL,
    line_key   uuid    NOT NULL, -- made by the till
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    name       text    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity >= 0), -- all of it, also what is paid
    sent       numeric NOT NULL DEFAULT 0 CHECK (sent >= 0), -- the kitchen knows
    paid       numeric NOT NULL DEFAULT 0 CHECK (paid >= 0 AND paid <= quantity),
    course     integer CHECK (course BETWEEN 1 AND 9),
    guest      integer CHECK (guest BETWEEN 1 AND 1000),
    note       text,
    line       jsonb   NOT NULL, -- as the till keeps it
    UNIQUE (company_id, order_id, line_key),
    FOREIGN KEY (company_id, order_id) REFERENCES pos.guest_order (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE pos.kitchen_ticket (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    order_id   uuid        NOT NULL,
    station_id uuid, -- empty: a kitchen without stations
    course     integer,
    state      text        NOT NULL DEFAULT 'COOKING' CHECK (state IN ('COOKING', 'READY', 'SERVED')),
    sent_at    timestamptz NOT NULL DEFAULT now(),
    ready_at   timestamptz,
    served_at  timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES pos.guest_order (company_id, id),
    FOREIGN KEY (company_id, station_id) REFERENCES pos.station (company_id, id)
);
CREATE INDEX ON pos.kitchen_ticket (company_id, sent_at) WHERE state <> 'SERVED';
CREATE INDEX ON pos.kitchen_ticket (company_id, order_id);
CREATE TABLE pos.kitchen_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    ticket_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    name       text    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity <> 0), -- below zero: do not make it any more
    guest      integer,
    note       text,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, ticket_id) REFERENCES pos.kitchen_ticket (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON pos.kitchen_line (company_id, ticket_id);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['dining_table', 'station', 'station_category', 'guest_order', 'guest_line', 'kitchen_ticket', 'kitchen_line'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'pos.' || name);
    END LOOP;
END $$;

ALTER TABLE pos.settings ADD COLUMN tips boolean NOT NULL DEFAULT false;
ALTER TABLE pos.sale ADD COLUMN tip numeric CHECK (tip > 0), ADD COLUMN guest_order text, ADD COLUMN guest_order_id uuid GENERATED ALWAYS AS (guest_order::uuid) STORED, ADD FOREIGN KEY (company_id, guest_order_id) REFERENCES pos.guest_order (company_id, id);
