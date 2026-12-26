-- People at a customer or supplier who may sign in and see what we share with them.
CREATE TABLE contacts.portal_person (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    email        text    NOT NULL,
    contact_id   uuid    NOT NULL,
    active       boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('contacts.portal_person');
CREATE UNIQUE INDEX portal_person_once ON contacts.portal_person (company_id, contact_id, lower(email)) WHERE archived_at IS NULL;
CREATE INDEX ON contacts.portal_person (company_id, lower(email));
CALL platform.protect_company_table('contacts.portal_person');

-- A code from an email works once, for ten minutes. Only fingerprints are kept.
CREATE TABLE contacts.portal_code (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    email      text        NOT NULL,
    code_hash  bytea       NOT NULL,
    tries      integer     NOT NULL DEFAULT 0,
    ends_at    timestamptz NOT NULL,
    UNIQUE (company_id, email)
);
CALL platform.protect_company_table('contacts.portal_code');
CREATE TABLE contacts.portal_session (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    email      text        NOT NULL,
    token_hash bytea       NOT NULL,
    ends_at    timestamptz NOT NULL,
    UNIQUE (company_id, token_hash)
);
CALL platform.protect_company_table('contacts.portal_session');
