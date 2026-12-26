-- From an opening to a new employee.
CREATE TABLE hr.opening (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    state         text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'CLOSED')),
    position_id   uuid,
    department_id uuid,
    branch_id     uuid,
    places        integer NOT NULL DEFAULT 1 CHECK (places BETWEEN 1 AND 1000),
    kind          text    NOT NULL DEFAULT 'FULL_TIME' CHECK (kind IN ('FULL_TIME', 'PART_TIME', 'TEMPORARY', 'INTERNSHIP')),
    pay           text,
    about         text,
    on_page       boolean NOT NULL DEFAULT true,
    opened_on     date,
    closes_on     date,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE hr.applicant (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    opening_id   uuid NOT NULL,
    state        text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'TALKS', 'OFFER', 'HIRED', 'REFUSED')),
    email        text,
    phone        text,
    source       text NOT NULL DEFAULT 'BY_HAND' CHECK (source IN ('PAGE', 'BY_HAND')),
    applied_on   date NOT NULL,
    letter       text,
    refused_why  text,
    erase_on     date,
    employee_id  uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, opening_id) REFERENCES hr.opening (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.applicant_file (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    applicant_id uuid        NOT NULL,
    name         text        NOT NULL,
    content_type text        NOT NULL,
    content      bytea       NOT NULL CHECK (length(content) <= 5000000),
    added_at     timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, applicant_id) REFERENCES hr.applicant (company_id, id)
);
CREATE TABLE hr.interview (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    name           text        NOT NULL,
    applicant_id   uuid        NOT NULL,
    interviewer_id uuid        NOT NULL REFERENCES platform.app_user,
    starts_at      timestamptz NOT NULL,
    minutes        integer     NOT NULL DEFAULT 45 CHECK (minutes BETWEEN 5 AND 600),
    place          text,
    about          text,
    score          integer CHECK (score BETWEEN 1 AND 5),
    opinion        text CHECK (opinion IN ('YES', 'NO', 'UNSURE')),
    reason         text,
    answered_at    timestamptz,
    UNIQUE (company_id, id),
    CHECK ((score IS NULL) = (opinion IS NULL)),
    FOREIGN KEY (company_id, applicant_id) REFERENCES hr.applicant (company_id, id)
);
CREATE TABLE hr.offer (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    applicant_id  uuid    NOT NULL,
    state         text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'ACCEPTED', 'DECLINED', 'TAKEN_BACK')),
    position_id   uuid,
    pay           numeric NOT NULL CHECK (pay >= 0),
    pay_for       text    NOT NULL DEFAULT 'MONTH' CHECK (pay_for IN ('HOUR', 'DAY', 'WEEK', 'MONTH', 'YEAR')),
    starts_on     date    NOT NULL,
    valid_until   date    NOT NULL,
    terms         text,
    answered_on   date,
    answer_note   text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, applicant_id) REFERENCES hr.applicant (company_id, id),
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id)
);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['opening', 'applicant', 'interview', 'offer'] LOOP
        CALL platform.make_record_table(('hr.' || name)::regclass);
        CALL platform.protect_company_table(('hr.' || name)::regclass);
    END LOOP;
    CALL platform.protect_company_table('hr.applicant_file');
END $$;
CREATE INDEX ON hr.applicant (company_id, opening_id, state);
CREATE INDEX ON hr.applicant (company_id, erase_on) WHERE erase_on IS NOT NULL;
CREATE INDEX ON hr.applicant_file (company_id, applicant_id);
CREATE INDEX ON hr.interview (company_id, applicant_id);
CREATE INDEX ON hr.interview (company_id, interviewer_id, starts_at);
CREATE INDEX ON hr.offer (company_id, applicant_id);
