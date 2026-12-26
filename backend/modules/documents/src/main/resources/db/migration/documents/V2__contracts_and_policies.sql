CREATE TABLE documents.contract (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    party        text NOT NULL,
    kind         text CHECK (kind IN ('CUSTOMER', 'SUPPLIER', 'RENT', 'WORK', 'INSURANCE', 'BANK', 'SILENCE', 'OTHER')),
    state        text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'CANCELLED', 'ENDED')),
    person_id    uuid REFERENCES platform.app_user,
    starts_on    date NOT NULL,
    ends_on      date CHECK (ends_on >= starts_on),
    renew_months integer CHECK (renew_months BETWEEN 1 AND 120),
    notice_days  integer NOT NULL DEFAULT 0 CHECK (notice_days BETWEEN 0 AND 730),
    value        numeric CHECK (value >= 0),
    document_id  uuid,
    note         text,
    UNIQUE (company_id, id),
    CHECK (renew_months IS NULL OR ends_on IS NOT NULL),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id)
);
CREATE TABLE documents.contract_duty (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    what       text    NOT NULL,
    whose      text    NOT NULL DEFAULT 'US' CHECK (whose IN ('US', 'THEM')),
    until_on   date,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES documents.contract (company_id, id)
);
CREATE TABLE documents.policy (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'ENDED')),
    -- Goes up each time everybody has to read it again.
    round       integer NOT NULL DEFAULT 0,
    text        text    NOT NULL,
    document_id uuid,
    role_id     uuid,
    days        integer NOT NULL DEFAULT 14 CHECK (days BETWEEN 1 AND 365),
    valid_from  date,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id),
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id)
);
-- Who had to read which round, with the text they saw, so nobody can change afterwards what was confirmed.
CREATE TABLE documents.policy_reading (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    policy_id    uuid    NOT NULL,
    round        integer NOT NULL,
    person_id    uuid    NOT NULL REFERENCES platform.app_user,
    due_on       date    NOT NULL,
    confirmed_at timestamptz,
    text         text,
    UNIQUE (company_id, policy_id, round, person_id),
    CHECK ((confirmed_at IS NULL) = (text IS NULL)),
    FOREIGN KEY (company_id, policy_id) REFERENCES documents.policy (company_id, id)
);
CREATE INDEX ON documents.contract_duty (company_id, parent_id);
CREATE INDEX ON documents.policy_reading (company_id, person_id) WHERE confirmed_at IS NULL;
CALL platform.make_record_table('documents.contract');
CALL platform.make_record_table('documents.policy');
CALL platform.protect_company_table('documents.contract');
CALL platform.protect_company_table('documents.contract_duty');
CALL platform.protect_company_table('documents.policy');
CALL platform.protect_company_table('documents.policy_reading');
