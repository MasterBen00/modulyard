-- Companies that already exist skip the setup guide.
ALTER TABLE platform.company
    ADD COLUMN setup_done    boolean NOT NULL DEFAULT true,
    ADD COLUMN modules_off   text[]  NOT NULL DEFAULT '{}',
    ADD COLUMN print_details text    NOT NULL DEFAULT '' CHECK (length(print_details) <= 1000),
    ADD COLUMN print_footer  text    NOT NULL DEFAULT '' CHECK (length(print_footer) <= 1000),
    ADD COLUMN print_layout  text    NOT NULL DEFAULT 'classic' CHECK (print_layout IN ('classic', 'bold', 'compact')),
    ADD COLUMN logo          bytea,
    ADD COLUMN logo_type     text    CHECK (logo_type IN ('image/png', 'image/jpeg'));
ALTER TABLE platform.company ALTER COLUMN setup_done SET DEFAULT false;
ALTER TABLE platform.company ALTER COLUMN time_zone DROP DEFAULT, ALTER COLUMN financial_year_month DROP DEFAULT;

ALTER TABLE platform.membership ADD COLUMN email_about text[] NOT NULL DEFAULT '{MENTION,TASK,REMINDER}';
ALTER TABLE platform.record_task ADD COLUMN reminded_at timestamptz;
CREATE INDEX job_problems ON platform.job (company_id, id DESC) WHERE status <> 'done';

CREATE TABLE platform.connection (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    kind            text        NOT NULL,
    connector       text        NOT NULL,
    live            boolean     NOT NULL DEFAULT false,
    settings        bytea       NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    last_success_at timestamptz,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id)
);
CREATE UNIQUE INDEX connection_one_active ON platform.connection (company_id, kind) WHERE active;

CREATE TABLE platform.connection_call (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL,
    connection_id uuid        NOT NULL,
    kind          text        NOT NULL,
    operation     text        NOT NULL,
    reference     text        NOT NULL,
    status        text        NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'done', 'failed', 'refused')),
    attempts      integer     NOT NULL DEFAULT 0,
    -- Private details are hidden before they are written here.
    request       jsonb       NOT NULL,
    answer        jsonb,
    error         text,
    took_ms       integer,
    created_at    timestamptz NOT NULL DEFAULT now(),
    finished_at   timestamptz,
    -- The same work asked for twice is one call.
    UNIQUE (company_id, kind, operation, reference),
    FOREIGN KEY (company_id, connection_id) REFERENCES platform.connection (company_id, id)
);
CREATE INDEX ON platform.connection_call (company_id, id DESC);
CALL platform.protect_company_table('platform.connection');
CALL platform.protect_company_table('platform.connection_call');
