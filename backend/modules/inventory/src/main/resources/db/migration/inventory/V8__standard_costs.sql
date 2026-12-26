-- What one piece should cost from a day on. Only compared with what it really cost; the books keep the real cost.
CREATE TABLE inventory.standard_cost (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    item_id    uuid NOT NULL,
    cost       numeric NOT NULL CHECK (cost >= 0),
    from_date  date NOT NULL,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('inventory.standard_cost');
CREATE UNIQUE INDEX standard_cost_day ON inventory.standard_cost (company_id, item_id, from_date) WHERE archived_at IS NULL;
CALL platform.protect_company_table('inventory.standard_cost');
