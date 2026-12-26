-- A second way to count what assets lose, such as the one the tax office wants. It is only a list and books nothing.
CREATE TABLE assets.book (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('assets.book');
CALL platform.protect_company_table('assets.book');
CREATE TABLE assets.book_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    category_id uuid    NOT NULL,
    way         text    NOT NULL CHECK (way IN ('REDUCING', 'STRAIGHT')),
    rate        numeric NOT NULL CHECK (rate > 0 AND rate <= 100),
    first_year  numeric NOT NULL DEFAULT 100 CHECK (first_year BETWEEN 0 AND 1000),
    most_cost   numeric CHECK (most_cost > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.book (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, category_id) REFERENCES assets.category (company_id, id)
);
CALL platform.protect_company_table('assets.book_rule');
CREATE INDEX ON assets.book_rule (company_id, parent_id);
-- What a round of planned maintenance needs.
CREATE TABLE assets.plan_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.plan (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('assets.plan_part');
CREATE INDEX ON assets.plan_part (company_id, parent_id);
