-- Freight, duty and other costs of getting goods here, shared over what came in.
CREATE TABLE inventory.landed_cost (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL DEFAULT 'Draft',
    state      text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE')),
    date       date    NOT NULL,
    split_by   text    NOT NULL DEFAULT 'VALUE' CHECK (split_by IN ('VALUE', 'QUANTITY')),
    total      numeric NOT NULL DEFAULT 0,
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('inventory.landed_cost');
CREATE TABLE inventory.landed_cost_receipt (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    receipt_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.landed_cost (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES inventory.receipt (company_id, id)
);
CREATE TABLE inventory.landed_cost_part (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    description text    NOT NULL CHECK (btrim(description) <> ''),
    amount      numeric NOT NULL CHECK (amount <> 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.landed_cost (company_id, id)
);
-- What each item gets, kept as it was worked out.
CREATE TABLE inventory.landed_cost_share (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    receipt_id uuid    NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL,
    value      numeric NOT NULL,
    amount     numeric NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES inventory.landed_cost (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES inventory.receipt (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['landed_cost', 'landed_cost_receipt', 'landed_cost_part', 'landed_cost_share'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'inventory.' || name);
        IF name <> 'landed_cost' THEN EXECUTE format('CREATE INDEX ON inventory.%I (company_id, parent_id)', name); END IF;
    END LOOP;
END $$;
