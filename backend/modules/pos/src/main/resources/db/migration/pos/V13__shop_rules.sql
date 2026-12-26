-- What head office decides for some tills. Whatever is empty comes from the settings for all tills.
CREATE TABLE pos.shop_rules (
    id                  uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id          uuid    NOT NULL REFERENCES platform.company,
    name                text    NOT NULL,
    price_list_id       uuid,
    max_discount        numeric CHECK (max_discount BETWEEN 0 AND 100),
    returns_by_managers text    NOT NULL DEFAULT 'SAME',
    receipt_note        text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name),
    CONSTRAINT shop_rules_returns_by_managers_check CHECK (returns_by_managers IN ('SAME', 'YES', 'NO')),
    FOREIGN KEY (company_id, price_list_id) REFERENCES catalogue.price_list (company_id, id)
);
CREATE TABLE pos.shop_button (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    name       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.shop_rules (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON pos.shop_button (parent_id);
CREATE TABLE pos.shop_method (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    method_id  uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.shop_rules (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, method_id) REFERENCES pos.method (company_id, id)
);
CREATE INDEX ON pos.shop_method (parent_id);
ALTER TABLE pos.till ADD COLUMN rules_id uuid, ADD COLUMN prices_at timestamptz,
    ADD FOREIGN KEY (company_id, rules_id) REFERENCES pos.shop_rules (company_id, id);
CALL platform.make_record_table('pos.shop_rules');
CALL platform.protect_company_table('pos.shop_rules');
CALL platform.protect_company_table('pos.shop_button');
CALL platform.protect_company_table('pos.shop_method');
