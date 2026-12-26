-- What somebody wants to reach.
CREATE TABLE hr.goal (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    employee_id uuid    NOT NULL,
    about       text,
    due_on      date,
    progress    integer NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    state       text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'DROPPED')),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
-- A time in which everybody, or one department, gets a review.
CREATE TABLE hr.review_round (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL CHECK (btrim(name) <> ''),
    state         text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING')),
    starts_on     date NOT NULL,
    ends_on       date NOT NULL CHECK (ends_on >= starts_on),
    due_on        date NOT NULL,
    department_id uuid,
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
-- The employee sees what the reviewer wrote only after it was shared.
CREATE TABLE hr.review (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    employee_id uuid NOT NULL,
    reviewer_id uuid NOT NULL REFERENCES platform.app_user,
    round_id    uuid,
    state       text NOT NULL DEFAULT 'WRITING' CHECK (state IN ('WRITING', 'SHARED', 'SEEN')),
    starts_on   date NOT NULL,
    ends_on     date NOT NULL CHECK (ends_on >= starts_on),
    due_on      date NOT NULL,
    self_text   text,
    text        text,
    rating      integer CHECK (rating BETWEEN 1 AND 5),
    plan        text,
    plan_until  date,
    shared_on   date,
    seen_on     date,
    answer      text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, round_id, employee_id),
    CHECK ((state = 'WRITING') = (shared_on IS NULL)),
    CHECK (state = 'WRITING' OR text IS NOT NULL),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, round_id) REFERENCES hr.review_round (company_id, id)
);
-- What colleagues say. The reviewer and HR read it; the employee is told only that people were asked.
CREATE TABLE hr.feedback (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    review_id   uuid NOT NULL,
    person_id   uuid NOT NULL REFERENCES platform.app_user,
    question    text NOT NULL,
    answer      text,
    answered_on date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, review_id, person_id),
    CHECK ((answer IS NULL) = (answered_on IS NULL)),
    FOREIGN KEY (company_id, review_id) REFERENCES hr.review (company_id, id)
);
CALL platform.make_record_table('hr.goal');
CALL platform.make_record_table('hr.review_round');
CALL platform.make_record_table('hr.review');
CALL platform.make_record_table('hr.feedback');
CALL platform.protect_company_table('hr.goal');
CALL platform.protect_company_table('hr.review_round');
CALL platform.protect_company_table('hr.review');
CALL platform.protect_company_table('hr.feedback');
CREATE INDEX ON hr.goal (company_id, employee_id);
CREATE INDEX ON hr.review (company_id, employee_id);
CREATE INDEX ON hr.review (company_id, reviewer_id);
CREATE INDEX ON hr.feedback (company_id, person_id);
