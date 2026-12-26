-- Places where vehicles stand to bring or take goods, and when each one is expected.
CREATE TABLE inventory.dock (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL,
    warehouse_id uuid NOT NULL,
    use          text NOT NULL CHECK (use IN ('BOTH', 'IN', 'OUT')),
    minutes      integer NOT NULL DEFAULT 60 CHECK (minutes BETWEEN 5 AND 1440),
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id)
);
CALL platform.make_record_table('inventory.dock');
CALL platform.protect_company_table('inventory.dock');

CREATE TABLE inventory.dock_visit (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    number      text NOT NULL,
    dock_id     uuid NOT NULL,
    purpose     text NOT NULL CHECK (purpose IN ('IN', 'OUT')),
    state       text NOT NULL CHECK (state IN ('PLANNED', 'ARRIVED', 'WORKING', 'DONE', 'MISSED', 'CANCELLED')),
    starts_at   timestamptz NOT NULL,
    minutes     integer NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    contact_id  uuid,
    vehicle     text,
    driver      text,
    phone       text,
    arrived_at  timestamptz,
    started_at  timestamptz,
    finished_at timestamptz,
    note        text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, dock_id) REFERENCES inventory.dock (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('inventory.dock_visit');
CALL platform.protect_company_table('inventory.dock_visit');
CREATE INDEX ON inventory.dock_visit (company_id, dock_id, starts_at);

CREATE TABLE inventory.dock_receipt (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id  uuid NOT NULL,
    position   integer NOT NULL,
    receipt_id uuid NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.dock_visit (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, receipt_id) REFERENCES inventory.receipt (company_id, id)
);
CALL platform.protect_company_table('inventory.dock_receipt');
CREATE INDEX ON inventory.dock_receipt (company_id, receipt_id);

-- In the order of the stops. What is delivered last is loaded first.
CREATE TABLE inventory.dock_load (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    parent_id   uuid NOT NULL,
    position    integer NOT NULL,
    delivery_id uuid NOT NULL,
    loaded      boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.dock_visit (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, delivery_id) REFERENCES inventory.delivery (company_id, id)
);
CALL platform.protect_company_table('inventory.dock_load');
CREATE INDEX ON inventory.dock_load (company_id, delivery_id);
