-- Where goods go after they came in.
CREATE TABLE inventory.put_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    item_id     uuid,
    category_id uuid,
    location_id uuid NOT NULL,
    most        numeric CHECK (most > 0),
    UNIQUE (company_id, id),
    CHECK ((item_id IS NULL) <> (category_id IS NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id),
    FOREIGN KEY (company_id, location_id) REFERENCES inventory.location (company_id, id)
);
CALL platform.make_record_table('inventory.put_rule');
CALL platform.protect_company_table('inventory.put_rule');
