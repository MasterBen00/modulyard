-- How a customer is doing, with a score that is worked out each morning, and when their contract is due again.
CREATE TABLE crm.care (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    contact_id   uuid    NOT NULL,
    name         text    NOT NULL,
    feeling      text    NOT NULL CHECK (feeling IN ('GOOD', 'UNSURE', 'BAD')),
    renews_on    date,
    every_months integer CHECK (every_months BETWEEN 1 AND 120),
    value        numeric CHECK (value >= 0),
    days_ahead   integer NOT NULL DEFAULT 60 CHECK (days_ahead BETWEEN 0 AND 365),
    health       text    NOT NULL DEFAULT 'GOOD' CHECK (health IN ('GOOD', 'WATCH', 'RISK')),
    score        integer NOT NULL DEFAULT 100 CHECK (score BETWEEN 0 AND 100),
    renewal_id   uuid,
    -- The renewal day the owner was asked to make a deal for by hand.
    asked_for    date,
    note         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, renewal_id) REFERENCES crm.deal (company_id, id)
);
CALL platform.make_record_table('crm.care');
CALL platform.protect_company_table('crm.care');
CREATE INDEX ON crm.care (company_id, renewal_id) WHERE renewal_id IS NOT NULL;

-- Emails that follow each other until the person replies.
CREATE TABLE crm.sequence (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('crm.sequence');
CALL platform.protect_company_table('crm.sequence');
CREATE TABLE crm.sequence_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    after_days integer NOT NULL CHECK (after_days BETWEEN 0 AND 365),
    subject    text    NOT NULL,
    text       text    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES crm.sequence (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('crm.sequence_step');
CREATE INDEX ON crm.sequence_step (company_id, parent_id, position);
CREATE TABLE crm.follow_up (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    sequence_id uuid        NOT NULL,
    lead_id     uuid,
    deal_id     uuid,
    -- Who the emails go to. A message from this address ends it.
    email       text        NOT NULL CHECK (email = lower(email)),
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    state       text        NOT NULL DEFAULT 'RUNNING' CHECK (state IN ('RUNNING', 'DONE', 'STOPPED')),
    reason      text,
    sent        integer     NOT NULL DEFAULT 0,
    next_on     date,
    started_at  timestamptz NOT NULL DEFAULT now(),
    ended_at    timestamptz,
    CHECK ((lead_id IS NULL) <> (deal_id IS NULL)),
    CHECK ((state = 'RUNNING') = (ended_at IS NULL)),
    CHECK ((state = 'RUNNING') = (next_on IS NOT NULL)),
    FOREIGN KEY (company_id, sequence_id) REFERENCES crm.sequence (company_id, id),
    FOREIGN KEY (company_id, lead_id) REFERENCES crm.lead (company_id, id),
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id)
);
CALL platform.protect_company_table('crm.follow_up');
-- One at a time for each person, so nobody gets two rows of emails at once.
CREATE UNIQUE INDEX follow_up_one ON crm.follow_up (company_id, email) WHERE state = 'RUNNING';
CREATE INDEX ON crm.follow_up (company_id, lead_id);
CREATE INDEX ON crm.follow_up (company_id, deal_id);
CREATE INDEX ON crm.follow_up (company_id, next_on) WHERE state = 'RUNNING';
