-- Signing in to services, messages they send us, and lists that are kept the same.
ALTER TABLE platform.connection
    ADD COLUMN tokens           bytea,
    ADD COLUMN tokens_until     timestamptz,
    ADD COLUMN failures         integer NOT NULL DEFAULT 0,
    ADD COLUMN broken_at        timestamptz,
    ADD COLUMN last_rejected_at timestamptz;

CREATE TABLE platform.connection_sign_in (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    connection_id uuid        NOT NULL,
    user_id       uuid        NOT NULL REFERENCES platform.app_user,
    state_hash    bytea       NOT NULL UNIQUE,
    verifier      bytea       NOT NULL,
    expires_at    timestamptz NOT NULL,
    FOREIGN KEY (company_id, connection_id) REFERENCES platform.connection (company_id, id)
);

CREATE TABLE platform.connection_message (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    connection_id uuid        NOT NULL,
    outside_id    text        NOT NULL,
    operation     text        NOT NULL,
    status        text        NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'done', 'failed')),
    -- Private details are hidden before they are written here.
    shown         jsonb       NOT NULL,
    -- Encrypted, and erased when the work is done.
    content       bytea,
    error         text,
    received_at   timestamptz NOT NULL DEFAULT now(),
    finished_at   timestamptz,
    -- A service may send the same message again and again. It counts once.
    UNIQUE (company_id, connection_id, outside_id),
    FOREIGN KEY (company_id, connection_id) REFERENCES platform.connection (company_id, id)
);
CREATE INDEX ON platform.connection_message (company_id, id DESC);

CREATE TABLE platform.connection_sync (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    connection_id uuid        NOT NULL,
    feed          text        NOT NULL,
    record_type   text        NOT NULL,
    mapping       jsonb       NOT NULL,
    -- Our field that says which record a new item belongs to, such as a code.
    match_field   text,
    every_minutes integer CHECK (every_minutes >= 15),
    next_at       timestamptz,
    cursor        text,
    active        boolean     NOT NULL DEFAULT true,
    version       integer     NOT NULL DEFAULT 1,
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, connection_id) REFERENCES platform.connection (company_id, id)
);
CREATE INDEX ON platform.connection_sync (company_id, connection_id);

CREATE TABLE platform.connection_sync_run (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL,
    sync_id     uuid        NOT NULL,
    status      text        NOT NULL DEFAULT 'running' CHECK (status IN ('running', 'done', 'failed')),
    cursor      text,
    added       integer     NOT NULL DEFAULT 0,
    changed     integer     NOT NULL DEFAULT 0,
    same        integer     NOT NULL DEFAULT 0,
    failed      integer     NOT NULL DEFAULT 0,
    error       text,
    started_at  timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    FOREIGN KEY (company_id, sync_id) REFERENCES platform.connection_sync (company_id, id)
);
CREATE INDEX ON platform.connection_sync_run (company_id, sync_id, id DESC);
CREATE UNIQUE INDEX connection_sync_one_run ON platform.connection_sync_run (sync_id) WHERE status = 'running';

CREATE TABLE platform.connection_item (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL,
    sync_id     uuid        NOT NULL,
    outside_id  text        NOT NULL,
    record_type text        NOT NULL,
    record_id   uuid,
    status      text        NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'done', 'failed')),
    error       text,
    -- What they sent last, encrypted. Needed to try a failed item again.
    source      bytea,
    -- By field: what we were given, and what was stored then. Shows who changed a value since.
    given       jsonb       NOT NULL DEFAULT '{}',
    stored      jsonb       NOT NULL DEFAULT '{}',
    -- Fields changed on both sides. Ours was kept.
    kept        text[]      NOT NULL DEFAULT '{}',
    synced_at   timestamptz,
    UNIQUE (company_id, sync_id, outside_id),
    FOREIGN KEY (company_id, sync_id) REFERENCES platform.connection_sync (company_id, id)
);
CREATE INDEX ON platform.connection_item (company_id, record_type, record_id);
CREATE INDEX ON platform.connection_item (company_id, sync_id) WHERE status = 'failed';

CALL platform.protect_company_table('platform.connection_sign_in');
CALL platform.protect_company_table('platform.connection_message');
CALL platform.protect_company_table('platform.connection_sync');
CALL platform.protect_company_table('platform.connection_sync_run');
CALL platform.protect_company_table('platform.connection_item');
