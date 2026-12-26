-- Rules that do something by themselves when a record is added or changed, or once a day.
CREATE TABLE platform.automation (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    name        text        NOT NULL CHECK (btrim(name) <> ''),
    record_type text        NOT NULL,
    starts_when text        NOT NULL CHECK (starts_when IN ('CREATED', 'CHANGED', 'SAVED', 'DAILY')),
    conditions  jsonb       NOT NULL,
    action      text        NOT NULL CHECK (action IN ('TASK', 'NOTICE', 'EMAIL', 'FIELD', 'WEBHOOK')),
    settings    jsonb       NOT NULL,
    -- At most one run for each record
    once        boolean     NOT NULL,
    active      boolean     NOT NULL DEFAULT true,
    -- Signs what is sent to another program, encrypted
    secret      bytea,
    -- The rule works with the rights of the person who saved it last
    works_as    uuid        NOT NULL REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id)
);
CREATE INDEX automation_waiting_for ON platform.automation (company_id, record_type) WHERE active;

CREATE TABLE platform.automation_run (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    automation_id uuid        NOT NULL,
    -- The same for a job that is started twice after a crash
    run_key       uuid        NOT NULL,
    record_id     uuid        NOT NULL,
    record_name   text        NOT NULL,
    status        text        NOT NULL CHECK (status IN ('waiting', 'done', 'failed')),
    result        text,
    message       jsonb,
    attempts      integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    finished_at   timestamptz,
    UNIQUE (company_id, automation_id, run_key),
    FOREIGN KEY (company_id, automation_id) REFERENCES platform.automation (company_id, id) ON DELETE CASCADE
);
CREATE INDEX automation_run_of ON platform.automation_run (company_id, automation_id, record_id);
CREATE INDEX automation_run_old ON platform.automation_run (created_at);

CALL platform.protect_company_table('platform.automation');
CALL platform.protect_company_table('platform.automation_run');
