CALL platform.open_module_schema('marketing');

CREATE TABLE marketing.settings (
    company_id     uuid PRIMARY KEY REFERENCES platform.company,
    from_name      text,
    reply_to       text,
    postal_address text,
    per_hour       integer NOT NULL DEFAULT 500 CHECK (per_hour BETWEEN 1 AND 20000),
    quiet_from     text CHECK (quiet_from ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    quiet_to       text CHECK (quiet_to ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    bounce_percent integer NOT NULL DEFAULT 10 CHECK (bounce_percent BETWEEN 1 AND 100),
    CHECK ((quiet_from IS NULL) = (quiet_to IS NULL) AND coalesce(quiet_from <> quiet_to, true))
);

-- What people can choose to get or not.
CREATE TABLE marketing.topic (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    UNIQUE (company_id, id)
);

-- One row for each address. Without one that says ALLOWED, no campaign mail goes there.
CREATE TABLE marketing.consent (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    email        text    NOT NULL CHECK (email = lower(email)),
    contact_id   uuid,
    state        text    NOT NULL DEFAULT 'ALLOWED' CHECK (state IN ('PENDING', 'ALLOWED', 'LEFT')),
    blocked      text    CHECK (blocked IN ('BOUNCE', 'COMPLAINT')),
    how          text    CHECK (how IN ('FORM', 'PAGE', 'WRITTEN', 'SPOKEN', 'OTHER_SYSTEM')),
    wording      text,
    source       text,
    given_on     date,
    asked_at     timestamptz,
    left_at      timestamptz,
    soft_bounces integer NOT NULL DEFAULT 0,
    -- Changes when an address in an email must stop working.
    key          uuid    NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, email),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    CHECK (state <> 'ALLOWED' OR (how IS NOT NULL AND wording IS NOT NULL AND source IS NOT NULL AND given_on IS NOT NULL))
);
CREATE INDEX ON marketing.consent (company_id, contact_id);

CREATE TABLE marketing.topic_off (
    company_id uuid NOT NULL REFERENCES platform.company,
    consent_id uuid NOT NULL,
    topic_id   uuid NOT NULL,
    PRIMARY KEY (company_id, consent_id, topic_id),
    FOREIGN KEY (company_id, consent_id) REFERENCES marketing.consent (company_id, id),
    FOREIGN KEY (company_id, topic_id) REFERENCES marketing.topic (company_id, id)
);

CREATE TABLE marketing.audience (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid  NOT NULL REFERENCES platform.company,
    name          text  NOT NULL CHECK (btrim(name) <> ''),
    kind          text  NOT NULL DEFAULT 'LIVE' CHECK (kind IN ('LIVE', 'FIXED')),
    about         text,
    filters       jsonb NOT NULL DEFAULT '[]',
    worked_out_at timestamptz,
    UNIQUE (company_id, id)
);
CREATE TABLE marketing.audience_member (
    company_id  uuid NOT NULL REFERENCES platform.company,
    audience_id uuid NOT NULL,
    contact_id  uuid NOT NULL,
    PRIMARY KEY (company_id, audience_id, contact_id),
    FOREIGN KEY (company_id, audience_id) REFERENCES marketing.audience (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);

CREATE TABLE marketing.template (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid  NOT NULL REFERENCES platform.company,
    name       text  NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    subject    text  NOT NULL DEFAULT '',
    preview    text  NOT NULL DEFAULT '',
    blocks     jsonb NOT NULL DEFAULT '[]',
    UNIQUE (company_id, id)
);

CREATE TABLE marketing.campaign (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL CHECK (btrim(name) <> ''),
    state           text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SCHEDULED', 'SENDING', 'CHOOSING', 'PAUSED', 'SENT', 'STOPPED')),
    audience_id     uuid,
    topic_id        uuid,
    cost            numeric CHECK (cost >= 0),
    per_hour        integer CHECK (per_hour BETWEEN 1 AND 20000),
    tag_links       boolean NOT NULL DEFAULT false,
    test            boolean NOT NULL DEFAULT false,
    test_share      integer CHECK (test_share BETWEEN 2 AND 100),
    test_hours      integer CHECK (test_hours BETWEEN 1 AND 168),
    test_by         text    CHECK (test_by IN ('CLICKS', 'HAND')),
    winner          text    CHECK (winner IN ('A', 'B')),
    choose_at       timestamptz,
    send_at         timestamptz,
    started_at      timestamptz,
    finished_at     timestamptz,
    stop_reason     text,
    note            text,
    -- How the audience was described when it was worked out.
    audience_text   text,
    -- Only the newest chain of jobs works. An older one sees another value here and ends.
    run             uuid,
    worked_at       timestamptz,
    mail_failures   integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, audience_id) REFERENCES marketing.audience (company_id, id),
    FOREIGN KEY (company_id, topic_id) REFERENCES marketing.topic (company_id, id)
);
CREATE TABLE marketing.campaign_version (
    company_id  uuid  NOT NULL REFERENCES platform.company,
    campaign_id uuid  NOT NULL,
    letter      text  NOT NULL CHECK (letter IN ('A', 'B')),
    subject     text  NOT NULL DEFAULT '',
    preview     text  NOT NULL DEFAULT '',
    blocks      jsonb NOT NULL DEFAULT '[]',
    PRIMARY KEY (company_id, campaign_id, letter),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id)
);

-- Why each contact of the audience gets the campaign or not, as it was when the audience was worked out.
CREATE TABLE marketing.selection (
    company_id  uuid        NOT NULL REFERENCES platform.company,
    campaign_id uuid        NOT NULL,
    contact_id  uuid        NOT NULL,
    included    boolean     NOT NULL,
    reason      text        NOT NULL,
    detail      text        NOT NULL,
    at          timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, campaign_id, contact_id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);

CREATE TABLE marketing.message (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    campaign_id   uuid    NOT NULL,
    contact_id    uuid    NOT NULL,
    consent_id    uuid    NOT NULL,
    email         text    NOT NULL CHECK (email = lower(email)),
    letter        text    CHECK (letter IN ('A', 'B')),
    state         text    NOT NULL CHECK (state IN ('HELD', 'WAITING', 'SENDING', 'SENT', 'SKIPPED', 'FAILED', 'UNSURE')),
    place         integer NOT NULL,
    note          text,
    tries         integer NOT NULL DEFAULT 0,
    not_before    timestamptz,
    claimed_at    timestamptz,
    sent_at       timestamptz,
    opened_at     timestamptz,
    clicked_at    timestamptz,
    replied_at    timestamptz,
    left_at       timestamptz,
    bounced_at    timestamptz,
    complained_at timestamptz,
    UNIQUE (company_id, id),
    -- One person gets one copy, whatever the code above does.
    UNIQUE (company_id, campaign_id, email),
    CHECK (letter IS NOT NULL OR state IN ('HELD', 'SKIPPED')),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, consent_id) REFERENCES marketing.consent (company_id, id)
);
CREATE INDEX ON marketing.message (company_id, campaign_id, state, place);
CREATE INDEX ON marketing.message (company_id, claimed_at);
CREATE INDEX ON marketing.message (company_id, email);
CREATE INDEX ON marketing.message (company_id, contact_id);

-- What people agreed to and when they left. It is only ever added to.
CREATE TABLE marketing.consent_event (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    consent_id uuid        NOT NULL,
    what       text        NOT NULL CHECK (what IN ('ASKED', 'GAVE', 'LEFT', 'TOPICS', 'BOUNCED', 'COMPLAINED', 'UNBLOCKED')),
    how        text,
    wording    text,
    source     text,
    message_id uuid,
    user_id    uuid        REFERENCES platform.app_user,
    at         timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, consent_id) REFERENCES marketing.consent (company_id, id),
    FOREIGN KEY (company_id, message_id) REFERENCES marketing.message (company_id, id)
);
CREATE INDEX ON marketing.consent_event (company_id, consent_id);
REVOKE UPDATE, DELETE ON marketing.consent_event FROM modulyard_app;

CREATE TABLE marketing.mail_link (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    campaign_id uuid NOT NULL,
    letter      text NOT NULL CHECK (letter IN ('A', 'B')),
    url         text NOT NULL CHECK (url ~* '^https?://'),
    UNIQUE (company_id, id),
    UNIQUE (company_id, campaign_id, letter, url),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id)
);
CREATE TABLE marketing.tracked_link (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    url         text NOT NULL CHECK (url ~* '^https?://'),
    campaign_id uuid,
    source      text,
    code        text NOT NULL UNIQUE,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id)
);
CREATE INDEX ON marketing.tracked_link (company_id, campaign_id);
CREATE TABLE marketing.click (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    mail_link_id    uuid,
    message_id      uuid,
    tracked_link_id uuid,
    -- For links outside emails: a one-way code of the day, address and browser, so nobody can be found with it.
    visitor         bytea,
    person          boolean     NOT NULL,
    why_not         text,
    at              timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(mail_link_id, tracked_link_id) = 1),
    CHECK ((mail_link_id IS NULL) = (message_id IS NULL)),
    CHECK (person = (why_not IS NULL)),
    FOREIGN KEY (company_id, mail_link_id) REFERENCES marketing.mail_link (company_id, id),
    FOREIGN KEY (company_id, message_id) REFERENCES marketing.message (company_id, id),
    FOREIGN KEY (company_id, tracked_link_id) REFERENCES marketing.tracked_link (company_id, id)
);
CREATE INDEX ON marketing.click (company_id, message_id, at);
CREATE INDEX ON marketing.click (company_id, mail_link_id);
CREATE INDEX ON marketing.click (company_id, tracked_link_id, visitor);
CREATE UNIQUE INDEX ON marketing.click (company_id, mail_link_id, message_id) WHERE person AND message_id IS NOT NULL;

CREATE TABLE marketing.delivery_result (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    message_id  uuid,
    email       text        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('BOUNCE', 'COMPLAINT', 'REPLY')),
    permanent   boolean     NOT NULL DEFAULT false,
    detail      text,
    external_id text,
    at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, external_id),
    FOREIGN KEY (company_id, message_id) REFERENCES marketing.message (company_id, id)
);
CREATE INDEX ON marketing.delivery_result (company_id, message_id);

CREATE TABLE marketing.form (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    name             text    NOT NULL CHECK (btrim(name) <> ''),
    title            text    NOT NULL,
    open             boolean NOT NULL DEFAULT false,
    ask_phone        boolean NOT NULL DEFAULT false,
    ask_organisation boolean NOT NULL DEFAULT false,
    ask_message      boolean NOT NULL DEFAULT false,
    wording          text,
    campaign_id      uuid,
    source           text,
    button           text    NOT NULL DEFAULT 'Send',
    thanks           text    NOT NULL,
    make_lead        boolean NOT NULL DEFAULT false,
    blocks           jsonb   NOT NULL DEFAULT '[]',
    code             text    NOT NULL UNIQUE,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id)
);
CREATE TABLE marketing.entry (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    form_id         uuid    NOT NULL,
    contact_id      uuid    NOT NULL,
    name            text    NOT NULL,
    email           text    NOT NULL,
    phone           text,
    organisation    text,
    message         text,
    agreed          boolean NOT NULL DEFAULT false,
    state           text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'DONE')),
    campaign_id     uuid,
    source          text,
    message_id      uuid,
    tracked_link_id uuid,
    -- A lead in CRM, when that module is there. It is no foreign key, as this module works without CRM.
    lead_id         uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, form_id) REFERENCES marketing.form (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id),
    FOREIGN KEY (company_id, message_id) REFERENCES marketing.message (company_id, id),
    FOREIGN KEY (company_id, tracked_link_id) REFERENCES marketing.tracked_link (company_id, id)
);
CREATE INDEX ON marketing.entry (company_id, campaign_id);
CREATE INDEX ON marketing.entry (company_id, form_id);
CREATE INDEX ON marketing.entry (company_id, contact_id);

-- Pictures in emails and on form pages. Mail programs fetch them without signing in.
CREATE TABLE marketing.picture (
    id           uuid PRIMARY KEY,
    company_id   uuid        NOT NULL REFERENCES platform.company,
    name         text        NOT NULL,
    content_type text        NOT NULL,
    size         bigint      NOT NULL,
    user_id      uuid        REFERENCES platform.app_user,
    created_at   timestamptz NOT NULL DEFAULT now()
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['topic', 'consent', 'audience', 'template', 'campaign', 'tracked_link', 'form', 'entry'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L::regclass)', 'marketing.' || t);
    END LOOP;
    FOREACH t IN ARRAY ARRAY['settings', 'topic', 'consent', 'topic_off', 'audience', 'audience_member', 'template', 'campaign', 'campaign_version', 'selection', 'message', 'consent_event',
                             'mail_link', 'tracked_link', 'click', 'delivery_result', 'form', 'entry', 'picture'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L::regclass)', 'marketing.' || t);
    END LOOP;
END $$;
CREATE INDEX ON marketing.consent USING gin (email platform.gin_trgm_ops);
CREATE INDEX ON marketing.entry USING gin (name platform.gin_trgm_ops);
