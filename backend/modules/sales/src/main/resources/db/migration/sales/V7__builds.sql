-- Products a seller puts together from choices, with rules for what goes with what.
CREATE TABLE sales.build (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid NOT NULL,
    about      text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE sales.build_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    question   text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('CHOICE', 'NUMBER')),
    optional   boolean NOT NULL DEFAULT false,
    least      numeric,
    most       numeric,
    step       numeric CHECK (step > 0),
    each_price numeric,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.build (company_id, id) ON DELETE CASCADE
);
CREATE TABLE sales.build_choice (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    parent_id     uuid    NOT NULL,
    position      integer NOT NULL,
    question      text    NOT NULL,
    name          text    NOT NULL,
    extra         numeric NOT NULL DEFAULT 0,
    item_id       uuid,
    item_quantity numeric CHECK (item_quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.build (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE sales.build_rule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    choice     text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('ONLY_WITH', 'NOT_WITH')),
    other      text    NOT NULL,
    why        text,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.build (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON sales.build_question (parent_id);
CREATE INDEX ON sales.build_choice (parent_id);
CREATE INDEX ON sales.build_rule (parent_id);
CALL platform.make_record_table('sales.build');
CALL platform.protect_company_table('sales.build');
CALL platform.protect_company_table('sales.build_question');
CALL platform.protect_company_table('sales.build_choice');
CALL platform.protect_company_table('sales.build_rule');
