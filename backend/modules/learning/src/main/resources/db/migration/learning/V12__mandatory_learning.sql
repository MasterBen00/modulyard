ALTER TABLE learning.enrolment DROP CONSTRAINT enrolment_how_check;
ALTER TABLE learning.enrolment ADD CONSTRAINT enrolment_how_check
    CHECK (how IN ('PERSON', 'ROLE', 'DEPARTMENT', 'POSITION', 'SELF', 'PUBLIC', 'RULE', 'BOUGHT', 'REQUIRED'));

CREATE TABLE learning.requirement (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    course_id uuid NOT NULL,
    version_id uuid NOT NULL,
    role_id uuid NOT NULL,
    role_name text NOT NULL,
    issued_on date NOT NULL DEFAULT current_date,
    due_on date NOT NULL CHECK (due_on >= issued_on),
    renew_days integer CHECK (renew_days BETWEEN 1 AND 3650),
    issued_by uuid NOT NULL REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, course_id, version_id, role_id, due_on),
    FOREIGN KEY (company_id, course_id, version_id) REFERENCES learning.course_version (company_id, course_id, id)
);
CALL platform.protect_company_table('learning.requirement');

CREATE TABLE learning.requirement_person (
    company_id uuid NOT NULL REFERENCES platform.company,
    requirement_id uuid NOT NULL,
    user_id uuid NOT NULL REFERENCES platform.app_user,
    enrolment_id uuid NOT NULL,
    exempt_reason text,
    exempt_by uuid REFERENCES platform.app_user,
    exempt_on date,
    PRIMARY KEY (company_id, requirement_id, user_id),
    FOREIGN KEY (company_id, requirement_id) REFERENCES learning.requirement (company_id, id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id),
    CHECK (num_nonnulls(exempt_reason, exempt_by, exempt_on) IN (0, 3))
);
CALL platform.protect_company_table('learning.requirement_person');
CREATE INDEX ON learning.requirement_person (company_id, user_id);
CREATE INDEX ON learning.requirement_person (company_id, enrolment_id);
