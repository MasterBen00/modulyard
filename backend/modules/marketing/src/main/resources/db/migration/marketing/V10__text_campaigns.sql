-- Texting needs a yes of its own: somebody who wants mail did not ask for texts.
CREATE TABLE marketing.text_consent (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    phone       text    NOT NULL,
    contact_id  uuid,
    state       text    NOT NULL DEFAULT 'ALLOWED' CHECK (state IN ('ALLOWED', 'LEFT')),
    how         text    NOT NULL CHECK (how IN ('WRITTEN', 'SPOKEN', 'OTHER_SYSTEM', 'PAGE')),
    wording     text    NOT NULL,
    source      text    NOT NULL,
    given_on    date    NOT NULL,
    left_at     timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, phone),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    CHECK ((state = 'LEFT') = (left_at IS NOT NULL))
);
CALL platform.make_record_table('marketing.text_consent');
CALL platform.protect_company_table('marketing.text_consent');
CREATE INDEX ON marketing.text_consent (company_id, contact_id);

CREATE TABLE marketing.text_campaign (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENDING', 'PAUSED', 'SENT', 'STOPPED')),
    audience_id    uuid    NOT NULL,
    text           text    NOT NULL CHECK (length(text) <= 400),
    send_at        timestamptz,
    cost           numeric CHECK (cost >= 0),
    approved_by_id uuid    REFERENCES platform.app_user,
    started_at     timestamptz,
    finished_at    timestamptz,
    stop_reason    text,
    note           text,
    -- Only the newest chain of jobs works. An older one sees another value here and ends.
    run            uuid,
    begun          boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, audience_id) REFERENCES marketing.audience (company_id, id)
);
CALL platform.make_record_table('marketing.text_campaign');
CALL platform.protect_company_table('marketing.text_campaign');

CREATE TABLE marketing.text_message (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    campaign_id uuid NOT NULL,
    contact_id  uuid NOT NULL,
    consent_id  uuid,
    phone       text,
    state       text NOT NULL CHECK (state IN ('LEFT_OUT', 'WAITING', 'SENT', 'SKIPPED')),
    note        text NOT NULL,
    sent_at     timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.text_campaign (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, consent_id) REFERENCES marketing.text_consent (company_id, id),
    CHECK ((state = 'SENT') = (sent_at IS NOT NULL))
);
CALL platform.protect_company_table('marketing.text_message');
-- One person gets one copy.
CREATE UNIQUE INDEX ON marketing.text_message (company_id, campaign_id, phone) WHERE state <> 'LEFT_OUT';
CREATE INDEX ON marketing.text_message (company_id, phone, sent_at) WHERE sent_at IS NOT NULL;
CREATE INDEX ON marketing.text_message (company_id, contact_id);
CREATE INDEX ON marketing.text_message (company_id, consent_id);
