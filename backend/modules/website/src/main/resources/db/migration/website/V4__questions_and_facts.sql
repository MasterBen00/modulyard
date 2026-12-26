-- What people ask about a product, and facts that can be compared.
CREATE TABLE website.question (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    title       text NOT NULL,
    product_id  uuid NOT NULL,
    state       text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'SHOWN', 'MAILED', 'HIDDEN')),
    date        date NOT NULL,
    name        text NOT NULL,
    email       text NOT NULL CHECK (email = lower(email)),
    question    text NOT NULL,
    answer      text,
    mailed_at   timestamptz,
    CHECK (state NOT IN ('SHOWN', 'MAILED') OR answer IS NOT NULL),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
CREATE INDEX ON website.question (company_id, product_id);
CALL platform.make_record_table('website.question');
CREATE TABLE website.product_fact (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    value      text    NOT NULL CHECK (btrim(value) <> ''),
    FOREIGN KEY (company_id, parent_id) REFERENCES website.product (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON website.product_fact (company_id, parent_id);
CALL platform.protect_company_table('website.question');
CALL platform.protect_company_table('website.product_fact');
