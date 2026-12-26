-- A survey keeps answers without a name. An event has guests with a ticket.
CREATE TABLE marketing.survey (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    title      text    NOT NULL CHECK (btrim(title) <> ''),
    about      text,
    open       boolean NOT NULL DEFAULT false,
    thanks     text    NOT NULL,
    code       text    NOT NULL UNIQUE,
    UNIQUE (company_id, id)
);
CREATE TABLE marketing.survey_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    question   text    NOT NULL CHECK (btrim(question) <> ''),
    kind       text    NOT NULL CHECK (kind IN ('SCORE', 'STARS', 'YES_NO', 'CHOICE', 'TEXT')),
    choices    text,
    needed     boolean NOT NULL DEFAULT false,
    CHECK ((kind = 'CHOICE') = (choices IS NOT NULL)),
    FOREIGN KEY (company_id, parent_id) REFERENCES marketing.survey (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON marketing.survey_question (company_id, parent_id);
-- The words of the question are kept, so a changed question does not mix with the old one. The day only, so nobody can be found by the time.
CREATE TABLE marketing.survey_answer (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES platform.company,
    survey_id  uuid NOT NULL,
    reply_id   uuid NOT NULL,
    day        date NOT NULL,
    question   text NOT NULL,
    kind       text NOT NULL,
    answer     text NOT NULL,
    FOREIGN KEY (company_id, survey_id) REFERENCES marketing.survey (company_id, id)
);
CREATE INDEX ON marketing.survey_answer (company_id, survey_id);
CREATE TABLE marketing.event (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    name        text        NOT NULL CHECK (btrim(name) <> ''),
    state       text        NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'CANCELLED')),
    about       text,
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL,
    place       text,
    online_link text,
    seats       integer CHECK (seats > 0),
    open        boolean     NOT NULL DEFAULT false,
    thanks      text,
    survey_id   uuid,
    code        text        NOT NULL UNIQUE,
    -- What the guests know, so they hear of a change once.
    told_starts_at timestamptz,
    told_place  text,
    UNIQUE (company_id, id),
    CHECK (ends_at > starts_at),
    FOREIGN KEY (company_id, survey_id) REFERENCES marketing.survey (company_id, id)
);
CREATE TABLE marketing.guest (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    event_id    uuid NOT NULL,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    email       text NOT NULL CHECK (email = lower(email)),
    phone       text,
    state       text NOT NULL CHECK (state IN ('COMING', 'WAITING', 'CAME', 'CANCELLED')),
    came_at     timestamptz,
    reminded_at timestamptz,
    thanked_at  timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, event_id, email),
    FOREIGN KEY (company_id, event_id) REFERENCES marketing.event (company_id, id)
);
CALL platform.make_record_table('marketing.survey');
CALL platform.make_record_table('marketing.event');
CALL platform.make_record_table('marketing.guest');
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['survey', 'survey_question', 'survey_answer', 'event', 'guest'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'marketing.' || t);
    END LOOP;
END $$;
