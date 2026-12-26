-- Learners ask under a lesson, and the trainer and other learners answer.
ALTER TABLE learning.course ADD COLUMN talk boolean NOT NULL DEFAULT false;
CREATE TABLE learning.talk (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    course_id    uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    answers_id   uuid,
    -- A learner, or somebody who looks after the course.
    enrolment_id uuid,
    user_id      uuid REFERENCES platform.app_user,
    text         text        NOT NULL CHECK (btrim(text) <> '' AND length(text) <= 2000),
    created_at   timestamptz NOT NULL DEFAULT now(),
    hidden       boolean     NOT NULL DEFAULT false,
    settled      boolean     NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    CHECK ((enrolment_id IS NULL) <> (user_id IS NULL)),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id),
    FOREIGN KEY (company_id, answers_id) REFERENCES learning.talk (company_id, id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CALL platform.protect_company_table('learning.talk');
CREATE INDEX ON learning.talk (company_id, course_id, lesson, created_at);
CREATE INDEX ON learning.talk (company_id, answers_id);
CREATE INDEX ON learning.talk (company_id, enrolment_id);
