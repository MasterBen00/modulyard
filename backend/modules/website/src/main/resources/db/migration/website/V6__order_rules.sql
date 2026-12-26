-- Orders somebody should look at before they go out, such as a very large first one.
CREATE TABLE website.order_rule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    kind       text NOT NULL CHECK (kind IN ('TOTAL', 'FIRST', 'MANY', 'CANCELLED', 'EMAIL')),
    amount     numeric CHECK (amount >= 0),
    count      integer CHECK (count BETWEEN 1 AND 100),
    ending     text,
    active     boolean NOT NULL,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('website.order_rule');
CALL platform.protect_company_table('website.order_rule');
ALTER TABLE website.store_order ADD COLUMN review text CHECK (review IN ('WAITING', 'GOOD')), ADD COLUMN review_why text;
CREATE INDEX ON website.store_order (company_id, lower(email));
