CALL platform.open_module_schema('inventory');

CREATE TABLE inventory.settings (
    company_id     uuid PRIMARY KEY REFERENCES platform.company,
    cost_method    text    NOT NULL DEFAULT 'AVERAGE' CHECK (cost_method IN ('AVERAGE', 'FIFO')),
    allow_negative boolean NOT NULL DEFAULT false
);
CREATE TABLE inventory.warehouse (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    address    text,
    branch_id  uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
-- name is the whole path, such as "Main / Aisle 2 / Shelf 4". Goods on their way wait in the receiving warehouse's own place.
CREATE TABLE inventory.location (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    warehouse_id uuid NOT NULL,
    parent_id    uuid,
    label        text NOT NULL CHECK (btrim(label) <> ''),
    name         text NOT NULL,
    kind         text NOT NULL DEFAULT 'STORAGE' CHECK (kind IN ('STORAGE', 'TRANSIT')),
    is_main      boolean NOT NULL DEFAULT false,
    barcode      text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, barcode),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.location (company_id, id)
);
CREATE UNIQUE INDEX location_main ON inventory.location (company_id, warehouse_id) WHERE is_main;
CREATE UNIQUE INDEX location_transit ON inventory.location (company_id, warehouse_id) WHERE kind = 'TRANSIT';
CREATE TABLE inventory.item_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    item_id     uuid NOT NULL,
    tracking    text NOT NULL DEFAULT 'NONE' CHECK (tracking IN ('NONE', 'BATCH', 'SERIAL')),
    issue_first text NOT NULL DEFAULT 'OLDEST' CHECK (issue_first IN ('OLDEST', 'EXPIRING')),
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE inventory.reorder_rule (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    item_id      uuid    NOT NULL,
    warehouse_id uuid    NOT NULL,
    at_least     numeric NOT NULL CHECK (at_least >= 0),
    fill_to      numeric NOT NULL,
    supplier_id  uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id, warehouse_id),
    CHECK (fill_to >= at_least AND fill_to > 0),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id)
);
-- A batch, or one serial number.
CREATE TABLE inventory.lot (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    item_id    uuid NOT NULL,
    number     text NOT NULL CHECK (btrim(number) <> ''),
    made_on    date,
    expires_on date,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE UNIQUE INDEX lot_number ON inventory.lot (company_id, item_id, lower(number));

-- What is where right now. owner_contact_id is set for goods that belong to someone else.
CREATE TABLE inventory.stock (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid        NOT NULL REFERENCES platform.company,
    item_id          uuid        NOT NULL,
    location_id      uuid        NOT NULL,
    lot_id           uuid,
    owner_contact_id uuid,
    serial           boolean     NOT NULL,
    quantity         numeric     NOT NULL,
    reserved         numeric     NOT NULL DEFAULT 0,
    since            timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE NULLS NOT DISTINCT (company_id, item_id, location_id, lot_id, owner_contact_id),
    CONSTRAINT never_promise_more_than_there_is CHECK (reserved BETWEEN 0 AND greatest(quantity, 0)),
    CHECK (NOT serial OR quantity IN (0, 1)),
    CHECK (quantity >= 0 OR (lot_id IS NULL AND owner_contact_id IS NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, lot_id) REFERENCES inventory.lot (company_id, id),
    FOREIGN KEY (company_id, owner_contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE UNIQUE INDEX a_serial_is_in_one_place ON inventory.stock (company_id, lot_id) WHERE serial AND quantity > 0;
CREATE INDEX ON inventory.stock (company_id, location_id) WHERE quantity <> 0;

-- Every change, for ever. value is how much the worth of our own stock changed.
CREATE TABLE inventory.move (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid        NOT NULL REFERENCES platform.company,
    item_id          uuid        NOT NULL,
    from_id          uuid,
    to_id            uuid,
    lot_id           uuid,
    owner_contact_id uuid,
    quantity         numeric     NOT NULL CHECK (quantity > 0),
    value            numeric     NOT NULL,
    date             date        NOT NULL,
    at               timestamptz NOT NULL DEFAULT clock_timestamp(),
    reason           text        NOT NULL,
    contact_id       uuid,
    source_type      text        NOT NULL,
    source_id        uuid        NOT NULL,
    source_number    text        NOT NULL,
    UNIQUE (company_id, id),
    CHECK (from_id IS NOT NULL OR to_id IS NOT NULL),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, from_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, lot_id) REFERENCES inventory.lot (company_id, id),
    FOREIGN KEY (company_id, owner_contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON inventory.move (company_id, item_id, date);
CREATE INDEX ON inventory.move (company_id, lot_id);
CREATE INDEX ON inventory.move (company_id, source_id);
-- Our own stock of an item over all warehouses, and what it is worth.
CREATE TABLE inventory.item_value (
    company_id uuid    NOT NULL REFERENCES platform.company,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL DEFAULT 0,
    value      numeric NOT NULL DEFAULT 0,
    last_cost  numeric NOT NULL DEFAULT 0,
    PRIMARY KEY (company_id, item_id),
    CHECK (quantity <> 0 OR value = 0),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- What came in and has not left yet, in order. First in, first out uses its value; ageing uses its day.
CREATE TABLE inventory.cost_layer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    item_id    uuid    NOT NULL,
    move_id    uuid    NOT NULL,
    date       date    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity >= 0),
    value      numeric NOT NULL CHECK (value >= 0),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, move_id) REFERENCES inventory.move (company_id, id)
);
CREATE INDEX ON inventory.cost_layer (company_id, item_id, id) WHERE quantity > 0;

CREATE FUNCTION inventory.guard_move() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'A stock movement never changes'; END $$;
CREATE TRIGGER guard BEFORE UPDATE OR DELETE ON inventory.move FOR EACH ROW EXECUTE FUNCTION inventory.guard_move();
CREATE FUNCTION inventory.in_own_unit(item uuid, unit uuid, quantity numeric) RETURNS numeric LANGUAGE sql STABLE AS
    'SELECT quantity * coalesce((SELECT p.quantity FROM catalogue.item_pack p WHERE p.parent_id = item AND p.unit_id = unit), 1)';

-- ---- documents
CREATE TABLE inventory.receipt (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL DEFAULT 'Draft',
    kind         text NOT NULL CHECK (kind IN ('SUPPLIER', 'CUSTOMER_RETURN', 'OPENING')),
    state        text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE', 'CANCELLED')),
    contact_id   uuid,
    date         date NOT NULL,
    warehouse_id uuid NOT NULL,
    location_id  uuid,
    reference    text,
    order_number text,
    theirs       boolean NOT NULL DEFAULT false,
    close_rest   boolean NOT NULL DEFAULT false,
    note         text,
    UNIQUE (company_id, id),
    CHECK (contact_id IS NOT NULL OR kind = 'OPENING'),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id)
);
CREATE TABLE inventory.receipt_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    received   numeric CHECK (received >= 0),
    cost       numeric CHECK (cost >= 0),
    lots       text[],
    expires_on date,
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.receipt (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE inventory.delivery (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL DEFAULT 'Draft',
    kind         text NOT NULL CHECK (kind IN ('CUSTOMER', 'SUPPLIER_RETURN')),
    state        text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'READY', 'DONE', 'CANCELLED')),
    contact_id   uuid NOT NULL,
    date         date NOT NULL,
    warehouse_id uuid NOT NULL,
    urgent       boolean NOT NULL DEFAULT false,
    reserving    boolean NOT NULL DEFAULT false, -- takes new stock as soon as it arrives
    address      text,
    reference    text,
    order_number text,
    close_rest   boolean NOT NULL DEFAULT false,
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id)
);
CREATE TABLE inventory.delivery_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    picked     numeric CHECK (picked >= 0),
    lots       text[],
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.delivery (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE inventory.reservation (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    delivery_id uuid        NOT NULL,
    line_id     uuid        NOT NULL,
    stock_id    uuid        NOT NULL,
    quantity    numeric     NOT NULL CHECK (quantity > 0),
    at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, line_id, stock_id),
    FOREIGN KEY (company_id, delivery_id) REFERENCES inventory.delivery (company_id, id),
    FOREIGN KEY (company_id, stock_id) REFERENCES inventory.stock (company_id, id)
);
CREATE INDEX ON inventory.reservation (company_id, delivery_id);
CREATE INDEX ON inventory.reservation (company_id, stock_id);
CREATE TABLE inventory.transfer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL DEFAULT 'Draft',
    state      text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'SENT', 'DONE', 'CANCELLED')),
    date       date NOT NULL,
    from_id    uuid NOT NULL,
    to_id      uuid NOT NULL,
    reference  text,
    note       text,
    UNIQUE (company_id, id),
    CHECK (from_id <> to_id),
    FOREIGN KEY (company_id, from_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES inventory.location (company_id, id)
);
CREATE TABLE inventory.transfer_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    lots       text[],
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.transfer (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE inventory.adjustment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL DEFAULT 'Draft',
    state        text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE')),
    reason       text NOT NULL CHECK (reason IN ('DAMAGED', 'LOST', 'EXPIRED', 'OWN_USE', 'SAMPLE', 'FOUND')),
    date         date NOT NULL,
    location_id  uuid NOT NULL,
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id)
);
CREATE TABLE inventory.adjustment_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    lots       text[],
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.adjustment (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE inventory.stock_count (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL DEFAULT 'Draft',
    state        text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'COUNTING', 'REVIEW', 'DONE', 'CANCELLED')),
    date         date NOT NULL,
    warehouse_id uuid NOT NULL,
    location_id  uuid,
    category_id  uuid,
    blind        boolean NOT NULL DEFAULT false,
    note         text,
    started_at   timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id)
);
CREATE TABLE inventory.stock_count_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    item_id     uuid    NOT NULL,
    location_id uuid    NOT NULL,
    lot         text,
    expected    numeric,
    counted     numeric CHECK (counted >= 0),
    difference  numeric,
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.stock_count (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['warehouse', 'location', 'item_rule', 'reorder_rule', 'lot', 'receipt', 'delivery', 'transfer', 'adjustment', 'stock_count'] LOOP
        CALL platform.make_record_table(('inventory.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['receipt', 'delivery', 'transfer', 'adjustment', 'stock_count'] LOOP
        EXECUTE format('CREATE INDEX ON inventory.%I (company_id, parent_id)', name || '_line');
        EXECUTE format('CREATE UNIQUE INDEX ON inventory.%I (company_id, number) WHERE number <> ''Draft''', name);
        EXECUTE format('CREATE INDEX ON inventory.%I USING gin (number platform.gin_trgm_ops)', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'inventory' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('inventory.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON inventory.lot USING gin (number platform.gin_trgm_ops);
REVOKE UPDATE, DELETE ON inventory.move FROM modulyard_app;
