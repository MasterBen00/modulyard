-- What the company does with the data of people, what those people ask, and what went wrong.
CREATE TABLE risk.processing (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    purpose     text NOT NULL,
    people      text NOT NULL,
    data        text NOT NULL,
    basis       text NOT NULL CHECK (basis IN ('CONSENT', 'CONTRACT', 'LAW', 'LIFE', 'PUBLIC', 'INTEREST')),
    receivers   text,
    abroad      text,
    keep_for    text,
    safeguards  text,
    review_on   date,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('risk.processing');
CALL platform.protect_company_table('risk.processing');
CREATE TABLE risk.data_request (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    email       text,
    contact_id  uuid,
    kind        text    NOT NULL CHECK (kind IN ('SEE', 'CORRECT', 'ERASE', 'LIMIT', 'MOVE', 'STOP')),
    state       text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'REFUSED')),
    received_on date    NOT NULL,
    answer_by   date    NOT NULL CHECK (answer_by >= received_on),
    sure        boolean NOT NULL DEFAULT false,
    assignee_id uuid REFERENCES platform.app_user,
    answer      text,
    answered_on date,
    UNIQUE (company_id, id),
    CHECK ((state = 'OPEN') = (answered_on IS NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('risk.data_request');
CALL platform.protect_company_table('risk.data_request');
CREATE INDEX ON risk.data_request (company_id, contact_id);
CREATE TABLE risk.breach (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    name           text        NOT NULL CHECK (btrim(name) <> ''),
    state          text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    noticed_at     timestamptz NOT NULL,
    tell_by        timestamptz NOT NULL,
    what           text        NOT NULL,
    data           text,
    people_count   integer CHECK (people_count >= 0),
    harm           text        NOT NULL DEFAULT 'NOT_KNOWN' CHECK (harm IN ('NOT_KNOWN', 'UNLIKELY', 'POSSIBLE', 'HIGH')),
    why            text,
    office_told_at timestamptz,
    late_why       text,
    people_told_on date,
    measures       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('risk.breach');
CALL platform.protect_company_table('risk.breach');
