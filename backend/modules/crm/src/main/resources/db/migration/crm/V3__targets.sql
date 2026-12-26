-- What a seller should bring in some months, and what they themselves promise.
CREATE TABLE crm.target (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL CHECK (ends_on >= starts_on),
    target     numeric NOT NULL CHECK (target > 0),
    promised   numeric CHECK (promised >= 0),
    why        text,
    state      text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'PROMISED', 'AGREED')),
    promised_on date,
    agreed_by_id uuid  REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    CHECK (state = 'OPEN' OR promised IS NOT NULL),
    CHECK ((state = 'AGREED') = (agreed_by_id IS NOT NULL))
);
CREATE INDEX ON crm.target (company_id, person_id);
CALL platform.make_record_table('crm.target');
CALL platform.protect_company_table('crm.target');
