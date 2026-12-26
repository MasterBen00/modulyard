-- Emails between a colleague's own mailbox and people we know. What is not about a lead, deal or contact never gets here.
CREATE TABLE crm.own_email (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    activity_id uuid        NOT NULL,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    message_id  text        NOT NULL,
    sent        boolean     NOT NULL,
    address     text        NOT NULL,
    subject     text,
    text        text,
    files       text[]      NOT NULL DEFAULT '{}',
    -- What colleagues see who may open the record: everything, only the subject, or only that there was an email.
    share       text        NOT NULL CHECK (share IN ('ALL', 'SUBJECT', 'NOTHING')),
    at          timestamptz NOT NULL,
    UNIQUE (company_id, message_id),
    UNIQUE (company_id, activity_id),
    FOREIGN KEY (company_id, activity_id) REFERENCES crm.activity (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON crm.own_email (company_id, lower(address));
CALL platform.protect_company_table('crm.own_email');
CREATE TABLE crm.mail_choice (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid   NOT NULL REFERENCES platform.company,
    user_id    uuid   NOT NULL REFERENCES platform.app_user,
    share      text   NOT NULL CHECK (share IN ('ALL', 'SUBJECT', 'NOTHING')),
    -- Addresses, or whole domains such as example.com, that are never taken over.
    skip       text[] NOT NULL DEFAULT '{}',
    UNIQUE (company_id, user_id)
);
CALL platform.protect_company_table('crm.mail_choice');
