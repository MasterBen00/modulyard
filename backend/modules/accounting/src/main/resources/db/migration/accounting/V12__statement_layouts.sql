-- Statements the company lays out itself: which accounts stand on which line, and which lines add up to what.
CREATE TABLE accounting.statement_layout (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    covers     text NOT NULL CHECK (covers IN ('PERIOD', 'DAY')),
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('accounting.statement_layout');
CALL platform.protect_company_table('accounting.statement_layout');
CREATE TABLE accounting.statement_layout_line (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    parent_id     uuid    NOT NULL,
    position      integer NOT NULL,
    title         text    NOT NULL,
    does          text    NOT NULL CHECK (does IN ('HEADING', 'ACCOUNTS', 'SUM')),
    mark          text,
    account_kind  text,
    from_code     text,
    to_code       text,
    counted       text CHECK (counted IN ('IN', 'OUT')),
    each_account  boolean NOT NULL DEFAULT false,
    formula       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.statement_layout (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.statement_layout_line (company_id, parent_id);
CALL platform.protect_company_table('accounting.statement_layout_line');
