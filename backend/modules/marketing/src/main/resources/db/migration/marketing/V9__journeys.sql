-- Such a campaign has no audience. It stays ready, and journeys hand it one person at a time.
ALTER TABLE marketing.campaign ADD COLUMN for_journeys boolean NOT NULL DEFAULT false;
CREATE TABLE marketing.journey (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING', 'PAUSED', 'ENDED')),
    audience_id uuid    NOT NULL,
    only_new    boolean NOT NULL DEFAULT false,
    goal_id     uuid,
    note        text,
    started_at  timestamptz,
    stop_reason text,
    -- Only the newest chain of jobs works. An older one sees another value here and ends.
    run         uuid,
    looked_at   timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, audience_id) REFERENCES marketing.audience (company_id, id),
    FOREIGN KEY (company_id, goal_id) REFERENCES marketing.audience (company_id, id)
);
CALL platform.make_record_table('marketing.journey');
CALL platform.protect_company_table('marketing.journey');
CREATE TABLE marketing.journey_step (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    kind        text    NOT NULL CHECK (kind IN ('MAIL', 'WAIT', 'IF', 'TELL', 'END')),
    campaign_id uuid,
    days        integer CHECK (days BETWEEN 0 AND 365),
    hours       integer CHECK (hours BETWEEN 0 AND 23),
    question    text    CHECK (question IN ('CLICKED', 'OPENED', 'REPLIED', 'AUDIENCE')),
    audience_id uuid,
    otherwise   text,
    next_step   text,
    member_id   uuid    REFERENCES platform.app_user,
    text        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES marketing.journey (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id),
    FOREIGN KEY (company_id, audience_id) REFERENCES marketing.audience (company_id, id)
);
CALL platform.protect_company_table('marketing.journey_step');
CREATE TABLE marketing.journey_person (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    journey_id   uuid        NOT NULL,
    contact_id   uuid        NOT NULL,
    consent_id   uuid        NOT NULL,
    -- BEFORE: was in the audience already when the journey began, and only new people take part.
    state        text        NOT NULL CHECK (state IN ('ON_WAY', 'DONE', 'GOAL', 'LEFT', 'BEFORE')),
    -- The step to do next. No key, because a step can be taken out while people are on their way.
    step_id      uuid,
    due_at       timestamptz,
    message_id   uuid,
    reason       text,
    entered_at   timestamptz NOT NULL DEFAULT now(),
    ended_at     timestamptz,
    UNIQUE (company_id, id),
    -- Once for each person, so nobody walks in circles.
    UNIQUE (company_id, journey_id, contact_id),
    CHECK (state <> 'ON_WAY' OR step_id IS NOT NULL AND due_at IS NOT NULL),
    FOREIGN KEY (company_id, journey_id) REFERENCES marketing.journey (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, consent_id) REFERENCES marketing.consent (company_id, id),
    FOREIGN KEY (company_id, message_id) REFERENCES marketing.message (company_id, id)
);
CREATE INDEX ON marketing.journey_person (company_id, journey_id, due_at) WHERE state = 'ON_WAY';
CALL platform.protect_company_table('marketing.journey_person');
CREATE TABLE marketing.journey_pass (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    person_id  uuid        NOT NULL,
    step_id    uuid        NOT NULL,
    -- For a question: the answer.
    yes        boolean,
    at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, person_id, step_id),
    FOREIGN KEY (company_id, person_id) REFERENCES marketing.journey_person (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON marketing.journey_pass (company_id, step_id);
CALL platform.protect_company_table('marketing.journey_pass');
