CALL platform.open_module_schema('crm');

-- Short lists people choose from.
CREATE TABLE crm.source (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE crm.interest (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE crm.reason (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    kind       text NOT NULL CHECK (kind IN ('WON', 'LOST')),
    UNIQUE (company_id, id)
);
CREATE TABLE crm.area (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    places     text[],
    UNIQUE (company_id, id)
);

CREATE TABLE crm.pipeline (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    position   integer NOT NULL DEFAULT 1,
    idle_days  integer NOT NULL DEFAULT 14 CHECK (idle_days BETWEEN 0 AND 365),
    UNIQUE (company_id, id)
);
CREATE TABLE crm.stage (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid    NOT NULL REFERENCES platform.company,
    pipeline_id       uuid    NOT NULL,
    name              text    NOT NULL,
    label             text    NOT NULL CHECK (btrim(label) <> ''),
    position          integer NOT NULL,
    chance            numeric NOT NULL DEFAULT 0 CHECK (chance BETWEEN 0 AND 100),
    needs_value       boolean NOT NULL DEFAULT false,
    needs_expected_on boolean NOT NULL DEFAULT false,
    needs_person      boolean NOT NULL DEFAULT false,
    needs_next_step   boolean NOT NULL DEFAULT false,
    needs_competitors boolean NOT NULL DEFAULT false,
    needs_interest    boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    UNIQUE (company_id, pipeline_id, id),
    FOREIGN KEY (company_id, pipeline_id) REFERENCES crm.pipeline (company_id, id)
);

CREATE TABLE crm.assign_rule (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    position       integer NOT NULL DEFAULT 1,
    area_id        uuid,
    interest_id    uuid,
    source_id      uuid,
    how            text    NOT NULL CHECK (how IN ('TURN', 'WORKLOAD')),
    last_person_id uuid    REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES crm.area (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id)
);
CREATE TABLE crm.assign_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    FOREIGN KEY (company_id, parent_id) REFERENCES crm.assign_rule (company_id, id)
);

CREATE TABLE crm.lead (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    organisation text,
    job_title    text,
    email        text,
    phone        text,
    city         text,
    state        text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'WORKING', 'CONVERTED', 'LOST')),
    source_id    uuid,
    interest_id  uuid,
    area_id      uuid,
    value        numeric CHECK (value >= 0),
    note         text,
    mine         boolean NOT NULL DEFAULT false,
    reason_id    uuid,
    close_note   text,
    closed_on    date,
    contact_id   uuid,
    UNIQUE (company_id, id),
    CHECK ((state IN ('CONVERTED', 'LOST')) = (closed_on IS NOT NULL)),
    CHECK ((state = 'CONVERTED') = (contact_id IS NOT NULL)),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES crm.area (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES crm.reason (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE crm.deal (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    contact_id   uuid    NOT NULL,
    person_id    uuid,
    pipeline_id  uuid    NOT NULL,
    stage_id     uuid    NOT NULL,
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'WON', 'LOST')),
    value        numeric CHECK (value >= 0),
    chance       numeric NOT NULL DEFAULT 0 CHECK (chance BETWEEN 0 AND 100),
    expected_on  date,
    next_step    text,
    next_step_on date,
    competitors  text[],
    source_id    uuid,
    interest_id  uuid,
    area_id      uuid,
    reason_id    uuid,
    close_note   text,
    closed_on    date,
    lead_id      uuid,
    note         text,
    UNIQUE (company_id, id),
    -- One lead can become only one deal.
    UNIQUE (company_id, lead_id),
    CHECK ((state = 'OPEN') = (closed_on IS NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, person_id) REFERENCES contacts.contact (company_id, id),
    -- The stage always belongs to the deal's own pipeline.
    FOREIGN KEY (company_id, pipeline_id, stage_id) REFERENCES crm.stage (company_id, pipeline_id, id),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES crm.area (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES crm.reason (company_id, id),
    FOREIGN KEY (company_id, lead_id) REFERENCES crm.lead (company_id, id)
);
-- One row each time a deal is in a stage, so the time in every stage can be added up.
CREATE TABLE crm.stage_visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    deal_id    uuid        NOT NULL,
    stage_id   uuid        NOT NULL,
    entered_at timestamptz NOT NULL,
    left_at    timestamptz CHECK (left_at >= entered_at),
    user_id    uuid        REFERENCES platform.app_user,
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id),
    FOREIGN KEY (company_id, stage_id) REFERENCES crm.stage (company_id, id)
);
CREATE UNIQUE INDEX one_stage_at_a_time ON crm.stage_visit (company_id, deal_id) WHERE left_at IS NULL;
CREATE INDEX ON crm.stage_visit (company_id, deal_id, entered_at);
CREATE INDEX ON crm.stage_visit (company_id, entered_at);

CREATE TABLE crm.activity (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    kind       text    NOT NULL CHECK (kind IN ('CALL', 'MEETING', 'EMAIL', 'NOTE')),
    date       date    NOT NULL,
    time       text    CHECK (time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    minutes    integer CHECK (minutes BETWEEN 1 AND 1440),
    place      text,
    done       boolean NOT NULL DEFAULT false,
    lead_id    uuid,
    deal_id    uuid,
    contact_id uuid,
    note       text,
    UNIQUE (company_id, id),
    CHECK (lead_id IS NOT NULL OR deal_id IS NOT NULL OR contact_id IS NOT NULL),
    FOREIGN KEY (company_id, lead_id) REFERENCES crm.lead (company_id, id),
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);

CREATE TABLE crm.email_template (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    subject    text NOT NULL,
    text       text NOT NULL,
    UNIQUE (company_id, id)
);
CREATE TABLE crm.web_form (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    title       text NOT NULL,
    intro       text,
    thanks      text NOT NULL,
    source_id   uuid,
    interest_id uuid,
    code        text NOT NULL UNIQUE,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id)
);
-- Every address we ever wrote to, with the secret part of its "no more emails" link.
CREATE TABLE crm.email_choice (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    email      text NOT NULL CHECK (email = lower(email)),
    code       text NOT NULL UNIQUE,
    stopped_at timestamptz,
    UNIQUE (company_id, email)
);
-- The same email handed over twice counts once.
CREATE TABLE crm.inbound_email (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    message_id  text        NOT NULL,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    came_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, message_id)
);
CREATE TABLE crm.calendar_feed (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    token_hash bytea       NOT NULL UNIQUE,
    made_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, user_id)
);
-- When the owner was last told, so nobody gets the same alert each morning.
CREATE TABLE crm.deal_alert (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    deal_id    uuid NOT NULL,
    kind       text NOT NULL CHECK (kind IN ('NO_NEXT_STEP', 'IDLE')),
    told_on    date NOT NULL,
    UNIQUE (company_id, deal_id, kind),
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['source', 'interest', 'reason', 'area', 'pipeline', 'stage', 'assign_rule', 'lead', 'deal', 'activity', 'email_template', 'web_form'] LOOP
        CALL platform.make_record_table(('crm.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'crm' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('crm.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON crm.stage (company_id, pipeline_id, position);
CREATE INDEX ON crm.assign_person (company_id, parent_id);
CREATE INDEX ON crm.lead USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON crm.lead USING gin (organisation platform.gin_trgm_ops);
CREATE INDEX ON crm.lead USING gin (email platform.gin_trgm_ops);
CREATE INDEX ON crm.lead USING gin (phone platform.gin_trgm_ops);
CREATE INDEX ON crm.lead (company_id, lower(email));
CREATE INDEX ON crm.lead (company_id, owner_id) WHERE state IN ('NEW', 'WORKING');
CREATE INDEX ON crm.lead (company_id, created_at);
CREATE INDEX ON crm.deal USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON crm.deal (company_id, stage_id) WHERE state = 'OPEN';
CREATE INDEX ON crm.deal (company_id, owner_id) WHERE state = 'OPEN';
CREATE INDEX ON crm.deal (company_id, contact_id);
CREATE INDEX ON crm.deal (company_id, closed_on);
CREATE INDEX ON crm.activity USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON crm.activity (company_id, deal_id, date);
CREATE INDEX ON crm.activity (company_id, lead_id, date);
CREATE INDEX ON crm.activity (company_id, contact_id);
CREATE INDEX ON crm.activity (company_id, owner_id, date);
