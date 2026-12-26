-- What goes with an item, or can be sold in its place. What customers often buy together is found by itself.
CREATE TABLE sales.suggestion (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    item_id    uuid NOT NULL,
    kind       text NOT NULL DEFAULT 'ADD' CHECK (kind IN ('ADD', 'INSTEAD')),
    other_id   uuid NOT NULL,
    why        text,
    UNIQUE (company_id, id),
    CHECK (item_id <> other_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, other_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('sales.suggestion');
CREATE UNIQUE INDEX ON sales.suggestion (company_id, item_id, other_id) WHERE archived_at IS NULL;
CALL platform.protect_company_table('sales.suggestion');
