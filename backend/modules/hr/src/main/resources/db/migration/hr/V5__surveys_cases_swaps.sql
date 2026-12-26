CREATE TABLE hr.survey (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    state         text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'CLOSED')),
    closes_on     date    NOT NULL,
    department_id uuid,
    -- With fewer answers than this nobody sees any, as it could be clear who said what.
    least         integer NOT NULL DEFAULT 5 CHECK (least >= 3),
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CREATE TABLE hr.survey_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('SCORE', 'TEXT')),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.survey (company_id, id)
);
-- Who was asked and who answered. Nothing here leads to an answer.
CREATE TABLE hr.survey_person (
    company_id  uuid    NOT NULL REFERENCES platform.company,
    survey_id   uuid    NOT NULL,
    employee_id uuid    NOT NULL,
    answered    boolean NOT NULL DEFAULT false,
    PRIMARY KEY (company_id, survey_id, employee_id),
    FOREIGN KEY (company_id, survey_id) REFERENCES hr.survey (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
-- No person, no time, and a number without a time in it. Answers of one person are not kept together either.
CREATE TABLE hr.survey_answer (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    question_id uuid    NOT NULL,
    score       integer CHECK (score BETWEEN 1 AND 5),
    text        text,
    CHECK (num_nonnulls(score, text) = 1),
    FOREIGN KEY (company_id, question_id) REFERENCES hr.survey_question (company_id, id)
);
CREATE INDEX ON hr.survey_answer (company_id, question_id);

CREATE TABLE hr.staff_case (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    kind        text NOT NULL CHECK (kind IN ('DISCIPLINE', 'GRIEVANCE')),
    employee_id uuid NOT NULL,
    handler_id  uuid REFERENCES platform.app_user,
    state       text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    happened_on date NOT NULL,
    answer_by   date,
    about       text NOT NULL,
    said        text,
    outcome     text CHECK (outcome IN ('NOTHING', 'TALK', 'WARNING', 'FINAL_WARNING', 'DISMISSAL', 'SOLVED', 'NOT_AGREED')),
    counts_until date,
    closed_on   date,
    UNIQUE (company_id, id),
    CHECK ((state = 'CLOSED') = (closed_on IS NOT NULL)),
    CHECK (state = 'OPEN' OR outcome IS NOT NULL),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.case_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    text       text    NOT NULL,
    present    text,
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.staff_case (company_id, id)
);

-- A shift somebody gives away, or one nobody has yet.
CREATE TABLE hr.swap (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    giver_id      uuid,
    department_id uuid,
    day           date NOT NULL,
    shift_id      uuid NOT NULL,
    taker_id      uuid CHECK (taker_id <> giver_id),
    state         text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'TAKEN', 'DONE', 'GONE')),
    note          text,
    created_by    uuid NOT NULL REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    CHECK (state NOT IN ('TAKEN', 'DONE') OR taker_id IS NOT NULL),
    FOREIGN KEY (company_id, giver_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, taker_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES hr.shift (company_id, id)
);
CREATE UNIQUE INDEX one_offer_a_day ON hr.swap (company_id, giver_id, day) WHERE state IN ('OPEN', 'TAKEN');

CALL platform.make_record_table('hr.survey');
CALL platform.make_record_table('hr.staff_case');
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['survey', 'survey_question', 'survey_person', 'survey_answer', 'staff_case', 'case_step', 'swap'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'hr.' || name);
    END LOOP;
END $$;
