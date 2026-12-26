-- Kinds of records that a company makes itself. Their fields are custom fields.
CREATE TABLE platform.own_type (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    key          text NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]{0,40}$'),
    title        text NOT NULL CHECK (btrim(title) <> ''),
    plural_title text NOT NULL CHECK (btrim(plural_title) <> ''),
    icon         text NOT NULL CHECK (icon ~ '^[a-z0-9-]{1,40}$'),
    created_at   timestamptz NOT NULL DEFAULT now(),
    archived_at  timestamptz,
    UNIQUE (company_id, key)
);
CALL platform.protect_company_table('platform.own_type');

CREATE TABLE platform.own_record (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    type_key   text NOT NULL,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, type_key) REFERENCES platform.own_type (company_id, key)
);
CALL platform.make_record_table('platform.own_record');
CALL platform.protect_company_table('platform.own_record');
CREATE INDEX ON platform.own_record (company_id, type_key, created_at);
