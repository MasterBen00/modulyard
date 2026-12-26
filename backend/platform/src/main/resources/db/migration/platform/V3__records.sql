CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Tables used by the record engine all carry these columns.
CREATE PROCEDURE platform.make_record_table(target regclass) LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s
        ADD COLUMN version     integer     NOT NULL DEFAULT 1,
        ADD COLUMN custom      jsonb       NOT NULL DEFAULT ''{}'',
        ADD COLUMN owner_id    uuid        REFERENCES platform.app_user,
        ADD COLUMN created_by  uuid        REFERENCES platform.app_user,
        ADD COLUMN created_at  timestamptz NOT NULL DEFAULT now(),
        ADD COLUMN updated_at  timestamptz NOT NULL DEFAULT now(),
        ADD COLUMN archived_at timestamptz', target);
END $$;
CALL platform.make_record_table('platform.branch');
CALL platform.make_record_table('platform.department');

CREATE TABLE platform.custom_field (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid     NOT NULL REFERENCES platform.company,
    record_type text     NOT NULL,
    key         text     NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]{0,40}$'),
    title       text     NOT NULL CHECK (btrim(title) <> ''),
    kind        text     NOT NULL,
    required    boolean  NOT NULL DEFAULT false,
    choices     text[]   NOT NULL DEFAULT '{}',
    link_to     text,
    position    integer  NOT NULL DEFAULT 0,
    archived_at timestamptz,
    UNIQUE (company_id, record_type, key)
);
CALL platform.protect_company_table('platform.custom_field');
