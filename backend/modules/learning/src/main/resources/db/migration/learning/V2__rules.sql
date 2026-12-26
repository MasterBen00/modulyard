-- Who has to take a course, looked at every morning.
CREATE TABLE learning.rule (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    course_id     uuid    NOT NULL,
    who           text    NOT NULL CHECK (who IN ('EVERYBODY', 'ROLE', 'DEPARTMENT', 'POSITION')),
    role_id       uuid,
    department_id uuid,
    -- The name of a position in HR, which may not be there.
    position      text,
    -- Only people who came on this day or later.
    since         date,
    days          integer CHECK (days BETWEEN 1 AND 3650),
    -- A new round starts this many days before a certificate ends.
    renew_before  integer NOT NULL CHECK (renew_before BETWEEN 0 AND 365),
    active        boolean NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CALL platform.make_record_table('learning.rule');
CALL platform.protect_company_table('learning.rule');
ALTER TABLE learning.enrolment DROP CONSTRAINT enrolment_how_check;
ALTER TABLE learning.enrolment ADD CONSTRAINT enrolment_how_check CHECK (how IN ('PERSON', 'ROLE', 'DEPARTMENT', 'POSITION', 'SELF', 'PUBLIC', 'RULE'));
