-- Offers for a while, such as 10% off, or buy ten and get one free.
CREATE TABLE sales.offer (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    kind          text    NOT NULL CHECK (kind IN ('PERCENT', 'FREE')),
    starts_on     date    NOT NULL,
    ends_on       date,
    code          text,
    customer_tag  text,
    item_id       uuid,
    category_id   uuid,
    with_item_id  uuid,
    min_quantity  numeric CHECK (min_quantity > 0),
    least_total   numeric CHECK (least_total > 0),
    percent       numeric CHECK (percent > 0 AND percent <= 100),
    buy           integer CHECK (buy > 0),
    free          integer CHECK (free > 0),
    free_item_id  uuid,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    CHECK (CASE kind WHEN 'PERCENT' THEN percent IS NOT NULL ELSE buy IS NOT NULL AND free IS NOT NULL END),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id),
    FOREIGN KEY (company_id, with_item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, free_item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('sales.offer');
CALL platform.protect_company_table('sales.offer');
ALTER TABLE sales.quote ADD offers boolean NOT NULL DEFAULT false, ADD offer_code text;
ALTER TABLE sales.sales_order ADD offers boolean NOT NULL DEFAULT false, ADD offer_code text;
-- The offer that gave this line its discount, or made it free.
ALTER TABLE sales.quote_line ADD offer_id uuid, ADD FOREIGN KEY (company_id, offer_id) REFERENCES sales.offer (company_id, id);
ALTER TABLE sales.sales_order_line ADD offer_id uuid, ADD FOREIGN KEY (company_id, offer_id) REFERENCES sales.offer (company_id, id);
