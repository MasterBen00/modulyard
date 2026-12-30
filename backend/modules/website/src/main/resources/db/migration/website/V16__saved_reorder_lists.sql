CREATE TABLE website.saved_list (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    site_id     uuid,
    customer_id uuid NOT NULL,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, customer_id) REFERENCES website.customer (company_id, id)
);
CALL platform.protect_company_table('website.saved_list');
CREATE UNIQUE INDEX ON website.saved_list (company_id, site_id, customer_id, lower(name)) NULLS NOT DISTINCT;

CREATE TABLE website.saved_list_line (
    company_id uuid NOT NULL,
    list_id    uuid NOT NULL,
    item_id    uuid NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (company_id, list_id, item_id),
    FOREIGN KEY (company_id, list_id) REFERENCES website.saved_list (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('website.saved_list_line');
