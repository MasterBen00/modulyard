CALL platform.open_module_schema('helpdesk');

CREATE TABLE helpdesk.working_hours (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    time_zone  text NOT NULL,
    UNIQUE (company_id, id)
);
CREATE TABLE helpdesk.working_day (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    day        text    NOT NULL CHECK (day IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    opens      text    NOT NULL CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    closes     text    NOT NULL CHECK (closes ~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'),
    CHECK (closes > opens),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.working_hours (company_id, id)
);
CREATE INDEX ON helpdesk.working_day (company_id, parent_id);
CREATE TABLE helpdesk.holiday (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    title      text    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.working_hours (company_id, id)
);
CREATE INDEX ON helpdesk.holiday (company_id, parent_id);

CREATE TABLE helpdesk.service_target (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid NOT NULL REFERENCES platform.company,
    name             text NOT NULL CHECK (btrim(name) <> ''),
    working_hours_id uuid NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, working_hours_id) REFERENCES helpdesk.working_hours (company_id, id)
);
CREATE TABLE helpdesk.service_goal (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid    NOT NULL REFERENCES platform.company,
    parent_id         uuid    NOT NULL,
    position          integer NOT NULL,
    priority          text    NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    first_reply_hours numeric CHECK (first_reply_hours > 0),
    solution_hours    numeric CHECK (solution_hours > 0),
    UNIQUE (company_id, parent_id, priority),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.service_target (company_id, id)
);

CREATE TABLE helpdesk.team (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    lead_id    uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id)
);
CREATE TABLE helpdesk.team_member (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    member_id  uuid    NOT NULL REFERENCES platform.app_user,
    skills     text[],
    away       boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, parent_id, member_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.team (company_id, id)
);
CREATE TABLE helpdesk.queue (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid    NOT NULL REFERENCES platform.company,
    name              text    NOT NULL CHECK (btrim(name) <> ''),
    team_id           uuid    NOT NULL,
    assign_by         text    NOT NULL DEFAULT 'HAND' CHECK (assign_by IN ('HAND', 'TURN', 'WORKLOAD', 'SKILL')),
    service_target_id uuid,
    in_form           boolean NOT NULL DEFAULT false,
    last_member_id    uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, team_id) REFERENCES helpdesk.team (company_id, id),
    FOREIGN KEY (company_id, service_target_id) REFERENCES helpdesk.service_target (company_id, id)
);

CREATE TABLE helpdesk.settings (
    company_id       uuid PRIMARY KEY REFERENCES platform.company,
    address          text,
    queue_id         uuid,
    form_open        boolean NOT NULL DEFAULT false,
    articles_open    boolean NOT NULL DEFAULT false,
    confirm          boolean NOT NULL DEFAULT true,
    survey           boolean NOT NULL DEFAULT true,
    warn_percent     integer NOT NULL DEFAULT 75 CHECK (warn_percent BETWEEN 1 AND 99),
    escalate_percent integer NOT NULL DEFAULT 90 CHECK (escalate_percent BETWEEN 1 AND 99),
    CHECK (escalate_percent >= warn_percent),
    FOREIGN KEY (company_id, queue_id) REFERENCES helpdesk.queue (company_id, id)
);

CREATE TABLE helpdesk.ticket (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    number          text        NOT NULL,
    subject         text        NOT NULL CHECK (btrim(subject) <> ''),
    description     text,
    state           text        NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'OPEN', 'WAITING', 'SOLVED', 'CLOSED', 'MERGED')),
    priority        text        NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    kind            text        CHECK (kind IN ('QUESTION', 'PROBLEM', 'REQUEST', 'COMPLAINT')),
    tags            text[],
    queue_id        uuid,
    assignee_id     uuid        REFERENCES platform.app_user,
    contact_id      uuid,
    requester_name  text,
    requester_email text,
    source          text        NOT NULL CHECK (source IN ('EMAIL', 'FORM', 'PORTAL', 'API', 'MANUAL')),
    due_at          timestamptz,
    escalated       boolean     NOT NULL DEFAULT false,
    first_reply_at  timestamptz,
    solved_at       timestamptz,
    reopened        integer     NOT NULL DEFAULT 0,
    merged_into_id  uuid,
    split_from_id   uuid,
    -- Part of the customer's secret address. A new value ends every address given out before.
    link_key        uuid        NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'MERGED') = (merged_into_id IS NOT NULL)),
    CHECK (merged_into_id <> id),
    FOREIGN KEY (company_id, queue_id) REFERENCES helpdesk.queue (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, merged_into_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, split_from_id) REFERENCES helpdesk.ticket (company_id, id)
);
CREATE INDEX ON helpdesk.ticket (company_id, state, due_at);
CREATE INDEX ON helpdesk.ticket (company_id, assignee_id, state);
CREATE INDEX ON helpdesk.ticket (company_id, contact_id);
CREATE INDEX ON helpdesk.ticket (company_id, merged_into_id);
CREATE INDEX ON helpdesk.ticket USING gin (subject platform.gin_trgm_ops);
CREATE INDEX ON helpdesk.ticket USING gin (description platform.gin_trgm_ops);
CREATE INDEX ON helpdesk.ticket USING gin (requester_email platform.gin_trgm_ops);

CREATE TABLE helpdesk.message (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    ticket_id      uuid        NOT NULL,
    kind           text        NOT NULL CHECK (kind IN ('CUSTOMER', 'REPLY', 'NOTE')),
    -- Written by a program: our own confirmations, or somebody's "I am on holiday".
    automatic      boolean     NOT NULL DEFAULT false,
    author_id      uuid        REFERENCES platform.app_user,
    author_name    text,
    author_email   text,
    text           text        NOT NULL,
    external_id    text,
    -- Belongs to an earlier customer of this ticket, so the one it has now cannot read it.
    hidden         boolean     NOT NULL DEFAULT false,
    sent_to        text,
    from_ticket_id uuid,
    created_at     timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (company_id, external_id),
    CONSTRAINT only_replies_are_sent CHECK (kind = 'REPLY' OR sent_to IS NULL),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, from_ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);
CREATE INDEX ON helpdesk.message (company_id, ticket_id, created_at);
CREATE INDEX ON helpdesk.message (company_id, lower(sent_to), created_at) WHERE automatic;

-- What was promised, kept as it was on that day, so new targets, hours or holidays do not change old results.
CREATE TABLE helpdesk.target_clock (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    ticket_id      uuid        NOT NULL,
    kind           text        NOT NULL CHECK (kind IN ('FIRST_REPLY', 'SOLUTION')),
    plan           text        NOT NULL,
    queue_id       uuid        NOT NULL,
    priority       text        NOT NULL,
    target_minutes integer     NOT NULL CHECK (target_minutes > 0),
    hours          jsonb       NOT NULL,
    started_at     timestamptz NOT NULL,
    due_at         timestamptz NOT NULL,
    warn_at        timestamptz NOT NULL,
    escalate_at    timestamptz NOT NULL,
    warned_at      timestamptz,
    escalated_at   timestamptz,
    stopped_at     timestamptz,
    used_minutes   integer,
    met            boolean,
    CHECK (met IS NULL OR stopped_at IS NOT NULL),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, queue_id) REFERENCES helpdesk.queue (company_id, id)
);
CREATE UNIQUE INDEX target_clock_one_running ON helpdesk.target_clock (company_id, ticket_id, kind) WHERE stopped_at IS NULL;
CREATE INDEX ON helpdesk.target_clock (company_id, ticket_id);
CREATE INDEX ON helpdesk.target_clock (company_id, stopped_at);
CREATE TABLE helpdesk.target_pause (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    ticket_id  uuid        NOT NULL,
    from_at    timestamptz NOT NULL,
    to_at      timestamptz CHECK (to_at >= from_at),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);
CREATE UNIQUE INDEX target_pause_one_open ON helpdesk.target_pause (company_id, ticket_id) WHERE to_at IS NULL;
CREATE INDEX ON helpdesk.target_pause (company_id, ticket_id);

CREATE TABLE helpdesk.ticket_link (
    company_id uuid        NOT NULL REFERENCES platform.company,
    first_id   uuid        NOT NULL,
    second_id  uuid        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, first_id, second_id),
    CHECK (first_id < second_id),
    FOREIGN KEY (company_id, first_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, second_id) REFERENCES helpdesk.ticket (company_id, id)
);
CREATE INDEX ON helpdesk.ticket_link (company_id, second_id);
-- Who has a ticket open right now.
CREATE TABLE helpdesk.presence (
    company_id uuid        NOT NULL REFERENCES platform.company,
    ticket_id  uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    writing    boolean     NOT NULL,
    seen_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, ticket_id, user_id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);

CREATE TABLE helpdesk.saved_reply (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    queue_id   uuid,
    text       text NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, queue_id) REFERENCES helpdesk.queue (company_id, id)
);
CREATE TABLE helpdesk.article (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    title       text    NOT NULL CHECK (btrim(title) <> ''),
    topic       text,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PUBLIC')),
    body        text    NOT NULL,
    helpful     integer NOT NULL DEFAULT 0,
    not_helpful integer NOT NULL DEFAULT 0,
    words       tsvector GENERATED ALWAYS AS (setweight(to_tsvector('english', title), 'A') || setweight(to_tsvector('english', coalesce(topic, '')), 'B') || to_tsvector('english', body)) STORED,
    UNIQUE (company_id, id)
);
CREATE INDEX ON helpdesk.article USING gin (words);
CREATE INDEX ON helpdesk.article USING gin (title platform.gin_trgm_ops);
CREATE TABLE helpdesk.article_feedback (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    article_id uuid        NOT NULL,
    helpful    boolean     NOT NULL,
    comment    text        CHECK (length(comment) <= 2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, article_id) REFERENCES helpdesk.article (company_id, id)
);
CREATE INDEX ON helpdesk.article_feedback (company_id, article_id);

CREATE TABLE helpdesk.survey (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    name        text        NOT NULL,
    ticket_id   uuid        NOT NULL,
    contact_id  uuid,
    asked_at    timestamptz NOT NULL DEFAULT now(),
    answered_at timestamptz,
    score       integer     CHECK (score BETWEEN 1 AND 5),
    comment     text,
    UNIQUE (company_id, id),
    -- One question for each ticket, also when it is solved twice.
    UNIQUE (company_id, ticket_id),
    CHECK ((score IS NULL) = (answered_at IS NULL)),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);

CALL platform.make_record_table('helpdesk.working_hours');
CALL platform.make_record_table('helpdesk.service_target');
CALL platform.make_record_table('helpdesk.team');
CALL platform.make_record_table('helpdesk.queue');
CALL platform.make_record_table('helpdesk.ticket');
CALL platform.make_record_table('helpdesk.saved_reply');
CALL platform.make_record_table('helpdesk.article');
CALL platform.make_record_table('helpdesk.survey');

CALL platform.protect_company_table('helpdesk.working_hours');
CALL platform.protect_company_table('helpdesk.working_day');
CALL platform.protect_company_table('helpdesk.holiday');
CALL platform.protect_company_table('helpdesk.service_target');
CALL platform.protect_company_table('helpdesk.service_goal');
CALL platform.protect_company_table('helpdesk.team');
CALL platform.protect_company_table('helpdesk.team_member');
CALL platform.protect_company_table('helpdesk.queue');
CALL platform.protect_company_table('helpdesk.settings');
CALL platform.protect_company_table('helpdesk.ticket');
CALL platform.protect_company_table('helpdesk.message');
CALL platform.protect_company_table('helpdesk.target_clock');
CALL platform.protect_company_table('helpdesk.target_pause');
CALL platform.protect_company_table('helpdesk.ticket_link');
CALL platform.protect_company_table('helpdesk.presence');
CALL platform.protect_company_table('helpdesk.saved_reply');
CALL platform.protect_company_table('helpdesk.article');
CALL platform.protect_company_table('helpdesk.article_feedback');
CALL platform.protect_company_table('helpdesk.survey');
