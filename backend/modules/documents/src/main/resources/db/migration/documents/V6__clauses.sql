-- A standard piece of text, used in many templates as {{clause.key}}.
CREATE TABLE documents.clause (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    key        text NOT NULL CHECK (key ~ '^[a-z0-9_]{1,60}$'),
    text       text NOT NULL,
    about      text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, key)
);
CALL platform.make_record_table('documents.clause');
CALL platform.protect_company_table('documents.clause');
