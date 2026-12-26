-- Some weeks after the end people say whether the course helped them at work.
ALTER TABLE learning.course ADD COLUMN later_weeks integer CHECK (later_weeks BETWEEN 1 AND 52);
CREATE TABLE learning.later_answer (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    enrolment_id uuid        NOT NULL,
    asked_at     timestamptz NOT NULL DEFAULT now(),
    stars        integer CHECK (stars BETWEEN 1 AND 5),
    text         text,
    given_at     timestamptz,
    UNIQUE (company_id, enrolment_id),
    CHECK ((stars IS NULL) = (given_at IS NULL)),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CALL platform.protect_company_table('learning.later_answer');
