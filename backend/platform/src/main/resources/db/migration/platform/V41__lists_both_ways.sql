-- What happens here to a record whose item is no longer in the outside list.
ALTER TABLE platform.connection_sync ADD COLUMN gone text NOT NULL DEFAULT 'keep' CHECK (gone IN ('keep', 'archive'));
ALTER TABLE platform.connection_sync_run ADD COLUMN gone integer NOT NULL DEFAULT 0;
-- Set when we archived the record because of that. It comes back with the item.
ALTER TABLE platform.connection_item ADD COLUMN gone_at timestamptz;
ALTER TABLE platform.sync_outcome DROP CONSTRAINT sync_outcome_outcome_check,
    ADD CONSTRAINT sync_outcome_outcome_check CHECK (outcome IN ('added', 'changed', 'same', 'failed', 'left_out', 'gone'));

-- A list of ours that other systems read at a secret address, or that we put on the file server.
CREATE TABLE platform.list_out (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    title         text        NOT NULL,
    record_type   text        NOT NULL,
    fields        text[]      NOT NULL,
    query         jsonb       NOT NULL,
    format        text        NOT NULL CHECK (format IN ('csv', 'json')),
    place         text        NOT NULL CHECK (place IN ('address', 'files')),
    token_hash    bytea UNIQUE,
    -- Encrypted, so the address can be shown again to those who manage connections.
    token         bytea,
    file_name     text,
    every_minutes integer CHECK (every_minutes >= 60),
    next_at       timestamptz,
    made_by       uuid,
    last_at       timestamptz,
    last_rows     integer,
    last_error    text,
    active        boolean     NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    CHECK ((place = 'address') = (token_hash IS NOT NULL)),
    CHECK ((place = 'files') = (file_name IS NOT NULL AND every_minutes IS NOT NULL))
);
CALL platform.protect_company_table('platform.list_out');
