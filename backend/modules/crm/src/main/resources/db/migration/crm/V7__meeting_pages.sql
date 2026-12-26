-- A page on which somebody outside picks a time to meet one of us, or all of us.
CREATE TABLE crm.meeting_page (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    title       text    NOT NULL,
    intro       text,
    kind        text    NOT NULL DEFAULT 'MEETING' CHECK (kind IN ('MEETING', 'CALL')),
    who         text    NOT NULL DEFAULT 'ONE' CHECK (who IN ('ONE', 'ALL')),
    minutes     integer NOT NULL CHECK (minutes BETWEEN 5 AND 480),
    pause       integer NOT NULL DEFAULT 0 CHECK (pause BETWEEN 0 AND 240),
    days        text    NOT NULL CHECK (days IN ('MON_FRI', 'SUN_THU', 'MON_SAT', 'SAT_THU', 'ALL')),
    from_time   text    NOT NULL CHECK (from_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    to_time     text    NOT NULL CHECK (to_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' AND to_time > from_time),
    notice      integer NOT NULL DEFAULT 4 CHECK (notice BETWEEN 0 AND 720),
    ahead       integer NOT NULL DEFAULT 30 CHECK (ahead BETWEEN 1 AND 180),
    place       text,
    source_id   uuid,
    interest_id uuid,
    code        text    NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id)
);
CALL platform.make_record_table('crm.meeting_page');
CALL platform.protect_company_table('crm.meeting_page');
CREATE TABLE crm.meeting_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    user_id    uuid    NOT NULL REFERENCES platform.app_user,
    FOREIGN KEY (company_id, parent_id) REFERENCES crm.meeting_page (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('crm.meeting_person');
CREATE TABLE crm.met (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    page_id     uuid        NOT NULL,
    activities  uuid[]      NOT NULL,
    name        text        NOT NULL,
    email       text        NOT NULL,
    token_hash  bytea       NOT NULL,
    reminded_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, token_hash),
    FOREIGN KEY (company_id, page_id) REFERENCES crm.meeting_page (company_id, id)
);
CALL platform.protect_company_table('crm.met');
CREATE INDEX ON crm.met USING gin (activities);
