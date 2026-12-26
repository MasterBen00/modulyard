-- A group that goes through a course together, on fixed days and with one trainer.
CREATE TABLE learning.class (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    course_id  uuid    NOT NULL,
    trainer_id uuid REFERENCES platform.app_user,
    state      text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PLANNED', 'CANCELLED')),
    starts_on  date    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('CLASSROOM', 'ONLINE')),
    place      text,
    link       text,
    places     integer NOT NULL CHECK (places BETWEEN 1 AND 1000),
    ends_on    date,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CALL platform.make_record_table('learning.class');
CALL platform.protect_company_table('learning.class');
CREATE TABLE learning.class_time (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    day        text    NOT NULL CHECK (day IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    starts     text    NOT NULL,
    minutes    integer NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.class (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.class_time');
CREATE TABLE learning.class_break (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    from_on    date    NOT NULL,
    until_on   date    NOT NULL CHECK (until_on >= from_on),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.class (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.class_break');
CREATE TABLE learning.class_learner (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    enrolment_id uuid    NOT NULL,
    UNIQUE (company_id, parent_id, enrolment_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.class (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CALL platform.protect_company_table('learning.class_learner');
ALTER TABLE learning.session
    ADD COLUMN trainer_id uuid REFERENCES platform.app_user,
    ADD COLUMN class_id   uuid,
    ADD FOREIGN KEY (company_id, class_id) REFERENCES learning.class (company_id, id);
CREATE INDEX ON learning.session (company_id, class_id) WHERE class_id IS NOT NULL;
CREATE INDEX ON learning.session (company_id, trainer_id, starts_at) WHERE trainer_id IS NOT NULL;
ALTER TABLE learning.session_place ADD COLUMN by_class boolean NOT NULL DEFAULT false;
