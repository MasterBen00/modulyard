-- What the company gives beside wages: insurance, meals, transport and so on.
CREATE TABLE hr.benefit (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    kind          text    NOT NULL CHECK (kind IN ('HEALTH', 'LIFE', 'ACCIDENT', 'MEAL', 'TRANSPORT', 'PHONE', 'HOUSING', 'OTHER')),
    provider      text,
    policy_no     text,
    ends_on       date,
    company_pays  numeric CHECK (company_pays >= 0),
    employee_pays numeric CHECK (employee_pays >= 0),
    family        boolean NOT NULL,
    about         text,
    note          text,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.benefit_holder (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    employee_id uuid NOT NULL,
    benefit_id  uuid NOT NULL,
    starts_on   date NOT NULL,
    ends_on     date CHECK (ends_on >= starts_on),
    member_no   text,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, benefit_id) REFERENCES hr.benefit (company_id, id)
);
CREATE TABLE hr.benefit_family (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person     text    NOT NULL,
    relation   text    NOT NULL CHECK (relation IN ('PARTNER', 'CHILD', 'PARENT', 'OTHER')),
    born_on    date,
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.benefit_holder (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON hr.benefit_family (company_id, parent_id);
CALL platform.make_record_table('hr.benefit');
CALL platform.protect_company_table('hr.benefit');
CALL platform.make_record_table('hr.benefit_holder');
CALL platform.protect_company_table('hr.benefit_holder');
CALL platform.protect_company_table('hr.benefit_family');
CREATE INDEX ON hr.benefit_holder (company_id, employee_id);
