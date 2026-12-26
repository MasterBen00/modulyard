-- What goes into a dish or drink that is made when it is sold. The till takes the ingredients from stock.
CREATE TABLE pos.recipe (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    item_id    uuid    NOT NULL,
    name       text    NOT NULL,
    makes      numeric NOT NULL CHECK (makes > 0),
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('pos.recipe');
CALL platform.protect_company_table('pos.recipe');
CREATE TABLE pos.recipe_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    unit_id    uuid,
    waste      numeric CHECK (waste BETWEEN 0 AND 500),
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.recipe (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CALL platform.protect_company_table('pos.recipe_part');
CREATE INDEX ON pos.recipe_part (company_id, parent_id, position);
