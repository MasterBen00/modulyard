-- One walk through the warehouse for several deliveries, each with its own basket.
CREATE TABLE inventory.pick_round (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    number       text        NOT NULL,
    warehouse_id uuid        NOT NULL,
    zone_id      uuid,
    state        text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'CANCELLED')),
    made_by      uuid        REFERENCES platform.app_user,
    made_at      timestamptz NOT NULL DEFAULT now(),
    ended_at     timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, zone_id) REFERENCES inventory.location (company_id, id)
);
CALL platform.protect_company_table('inventory.pick_round');
CREATE INDEX ON inventory.pick_round (company_id, state);
CREATE TABLE inventory.pick_step (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    round_id    uuid    NOT NULL,
    delivery_id uuid    NOT NULL,
    line_id     uuid    NOT NULL,
    stock_id    uuid    NOT NULL,
    location_id uuid    NOT NULL,
    item_id     uuid    NOT NULL,
    lot_id      uuid,
    basket      integer NOT NULL CHECK (basket > 0),
    quantity    numeric NOT NULL CHECK (quantity > 0),
    -- Empty until someone was at the shelf.
    got         numeric CHECK (got BETWEEN 0 AND quantity),
    UNIQUE (company_id, round_id, line_id, stock_id),
    FOREIGN KEY (company_id, round_id) REFERENCES inventory.pick_round (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, delivery_id) REFERENCES inventory.delivery (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, lot_id) REFERENCES inventory.lot (company_id, id)
);
CREATE INDEX ON inventory.pick_step (company_id, line_id, stock_id);
CALL platform.protect_company_table('inventory.pick_step');
