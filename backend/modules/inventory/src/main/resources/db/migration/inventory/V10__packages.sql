-- What a delivery is packed in. A package can stand in another one, such as boxes on a pallet.
CREATE TABLE inventory.package (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    kind         text    NOT NULL CHECK (kind IN ('BOX', 'BAG', 'CRATE', 'ROLL', 'PALLET', 'CONTAINER', 'OTHER')),
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    delivery_id  uuid    NOT NULL,
    inside_id    uuid,
    empty_weight numeric CHECK (empty_weight >= 0),
    most_weight  numeric CHECK (most_weight > 0),
    weighed      numeric CHECK (weighed > 0),
    length       numeric CHECK (length > 0),
    width        numeric CHECK (width > 0),
    height       numeric CHECK (height > 0),
    weight       numeric, -- empty when the weight of something in it is not known
    volume       numeric, -- litres
    note         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (inside_id <> id),
    FOREIGN KEY (company_id, delivery_id) REFERENCES inventory.delivery (company_id, id),
    FOREIGN KEY (company_id, inside_id) REFERENCES inventory.package (company_id, id)
);
CALL platform.make_record_table('inventory.package');
CALL platform.protect_company_table('inventory.package');
CREATE INDEX ON inventory.package (company_id, delivery_id);
CREATE INDEX ON inventory.package (company_id, inside_id);
CREATE TABLE inventory.package_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.package (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE INDEX ON inventory.package_line (company_id, parent_id);
CALL platform.protect_company_table('inventory.package_line');
