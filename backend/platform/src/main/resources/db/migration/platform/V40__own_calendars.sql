-- The calendar of one person at an outside service. The company registers the app once under Connections; each person signs in alone.
CREATE TABLE platform.own_calendar (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    user_id       uuid        NOT NULL REFERENCES platform.app_user,
    connection_id uuid        NOT NULL REFERENCES platform.connection ON DELETE CASCADE,
    tokens        bytea       NOT NULL,
    tokens_until  timestamptz,
    -- Whether what the person has to do here is written into their calendar too.
    sends         boolean     NOT NULL DEFAULT true,
    turn          integer     NOT NULL DEFAULT 0,
    next_at       timestamptz,
    read_at       timestamptz,
    error         text,
    failures      integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, user_id)
);
CALL platform.protect_company_table('platform.own_calendar');

-- Only when, never what: names of private events are not kept.
CREATE TABLE platform.own_calendar_busy (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    calendar_id uuid        NOT NULL REFERENCES platform.own_calendar ON DELETE CASCADE,
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL CHECK (ends_at > starts_at)
);
CREATE INDEX own_calendar_busy_when ON platform.own_calendar_busy (company_id, calendar_id, starts_at);
CALL platform.protect_company_table('platform.own_calendar_busy');

-- What we wrote there, so that it can be changed, removed, and not read back as something else.
CREATE TABLE platform.own_calendar_sent (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    calendar_id uuid        NOT NULL REFERENCES platform.own_calendar ON DELETE CASCADE,
    source      text        NOT NULL,
    outside_id  text        NOT NULL,
    said        text        NOT NULL,
    ends_at     timestamptz NOT NULL,
    UNIQUE (company_id, calendar_id, source)
);
CALL platform.protect_company_table('platform.own_calendar_sent');
