CREATE TABLE platform.saved_view (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    user_id     uuid    NOT NULL REFERENCES platform.app_user,
    record_type text    NOT NULL,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    shared      boolean NOT NULL DEFAULT false,
    settings    jsonb   NOT NULL,
    UNIQUE (company_id, user_id, record_type, name)
);
CREATE TABLE platform.record_comment (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    text        text        NOT NULL CHECK (btrim(text) <> '' AND length(text) <= 10000),
    created_at  timestamptz NOT NULL DEFAULT now(),
    deleted_at  timestamptz
);
CREATE INDEX ON platform.record_comment (company_id, record_type, record_id, id);
CREATE TABLE platform.record_follower (
    company_id  uuid NOT NULL REFERENCES platform.company,
    record_type text NOT NULL,
    record_id   uuid NOT NULL,
    user_id     uuid NOT NULL REFERENCES platform.app_user,
    PRIMARY KEY (company_id, record_type, record_id, user_id)
);
CREATE TABLE platform.record_task (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    title       text        NOT NULL CHECK (btrim(title) <> '' AND length(title) <= 500),
    assignee_id uuid        NOT NULL REFERENCES platform.app_user,
    due_on      date,
    done_at     timestamptz,
    created_by  uuid        NOT NULL REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON platform.record_task (company_id, record_type, record_id);
CREATE INDEX ON platform.record_task (company_id, assignee_id, due_on) WHERE done_at IS NULL;
CREATE TABLE platform.notification (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    text        text        NOT NULL,
    record_type text,
    record_id   uuid,
    created_at  timestamptz NOT NULL DEFAULT now(),
    read_at     timestamptz
);
CREATE INDEX ON platform.notification (company_id, user_id, id DESC);
CREATE TABLE platform.stored_file (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    record_type  text        NOT NULL,
    record_id    uuid        NOT NULL,
    name         text        NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 255),
    content_type text        NOT NULL,
    size         bigint      NOT NULL,
    sha256       bytea       NOT NULL,
    user_id      uuid        REFERENCES platform.app_user,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON platform.stored_file (company_id, record_type, record_id);
CREATE TABLE platform.number_sequence (
    company_id  uuid   NOT NULL REFERENCES platform.company,
    kind        text   NOT NULL,
    year        int    NOT NULL,
    last_number bigint NOT NULL,
    PRIMARY KEY (company_id, kind, year)
);
CREATE TABLE platform.api_key (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    user_id      uuid        NOT NULL REFERENCES platform.app_user,
    role_id      uuid        NOT NULL,
    name         text        NOT NULL CHECK (btrim(name) <> ''),
    token_hash   bytea       NOT NULL UNIQUE,
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz,
    expires_at   timestamptz,
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id) ON DELETE CASCADE
);
CREATE TABLE platform.import_run (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    record_type text        NOT NULL,
    file_name   text        NOT NULL,
    headers     text[]      NOT NULL,
    rows        jsonb       NOT NULL,
    row_count   integer     NOT NULL,
    mapping     jsonb       NOT NULL DEFAULT '{}',
    status      text        NOT NULL DEFAULT 'uploaded' CHECK (status IN ('uploaded', 'running', 'done', 'undone')),
    next_row    integer     NOT NULL DEFAULT 0,
    created_ids uuid[]      NOT NULL DEFAULT '{}',
    problems    jsonb       NOT NULL DEFAULT '[]',
    created_at  timestamptz NOT NULL DEFAULT now()
);
CALL platform.protect_company_table('platform.saved_view');
CALL platform.protect_company_table('platform.record_comment');
CALL platform.protect_company_table('platform.record_follower');
CALL platform.protect_company_table('platform.record_task');
CALL platform.protect_company_table('platform.notification');
CALL platform.protect_company_table('platform.stored_file');
CALL platform.protect_company_table('platform.number_sequence');
CALL platform.protect_company_table('platform.api_key');
CALL platform.protect_company_table('platform.import_run');
