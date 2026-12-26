CALL platform.open_module_schema('learning');

CREATE TABLE learning.settings (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL UNIQUE REFERENCES platform.company,
    code          text    NOT NULL UNIQUE,
    page_on       boolean NOT NULL DEFAULT false,
    title         text    NOT NULL,
    intro         text,
    remind_before integer NOT NULL DEFAULT 3 CHECK (remind_before BETWEEN 0 AND 90),
    remind_after  integer NOT NULL DEFAULT 1 CHECK (remind_after BETWEEN 0 AND 90)
);

-- The trainer is the owner. What belongs to a course has the same owner, so one rule limits trainers to their own courses.
CREATE TABLE learning.course (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    about          text,
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'LIVE', 'CLOSED')),
    live_number    integer CHECK (live_number > 0),
    days_to_finish integer CHECK (days_to_finish BETWEEN 1 AND 3650),
    staff_join     boolean NOT NULL DEFAULT false,
    public_join    boolean NOT NULL DEFAULT false,
    note           text,
    UNIQUE (company_id, id),
    CHECK (state = 'DRAFT' OR live_number IS NOT NULL)
);
CREATE TABLE learning.course_need (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    course_id  uuid    NOT NULL,
    CHECK (course_id <> parent_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.course (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CREATE TABLE learning.course_draft (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    course_id  uuid        NOT NULL,
    content    jsonb       NOT NULL,
    saved      integer     NOT NULL DEFAULT 1,
    saved_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, course_id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
-- Questions are kept beside the content, not in it, because they hold the right answers and the content goes to learners.
CREATE TABLE learning.course_version (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    course_id    uuid        NOT NULL,
    number       integer     NOT NULL CHECK (number > 0),
    content      jsonb       NOT NULL,
    questions    jsonb       NOT NULL,
    needs        uuid[]      NOT NULL DEFAULT '{}',
    note         text,
    published_at timestamptz NOT NULL DEFAULT now(),
    published_by uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, course_id, number),
    UNIQUE (company_id, course_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CREATE FUNCTION learning.never_changes() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A published course version never changes';
END $$;
CREATE TRIGGER version_never_changes BEFORE UPDATE OR DELETE ON learning.course_version FOR EACH ROW EXECUTE FUNCTION learning.never_changes();

CREATE TABLE learning.bank (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE learning.question (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    bank_id     uuid    NOT NULL,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    kind        text    NOT NULL CHECK (kind IN ('ONE', 'MANY', 'SHORT', 'OPEN')),
    points      numeric NOT NULL DEFAULT 1 CHECK (points > 0 AND points <= 1000),
    accepted    text,
    explanation text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, bank_id) REFERENCES learning.bank (company_id, id)
);
CREATE TABLE learning.question_choice (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    choice     text    NOT NULL CHECK (btrim(choice) <> ''),
    correct    boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.question (company_id, id) ON DELETE CASCADE
);

-- One person in one course. Either somebody who signs in, or a contact with a private link.
CREATE TABLE learning.enrolment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    course_id    uuid    NOT NULL,
    version_id   uuid    NOT NULL,
    user_id      uuid REFERENCES platform.app_user,
    contact_id   uuid,
    learner      text    NOT NULL,
    state        text    NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'DONE', 'STOPPED')),
    how          text    NOT NULL CHECK (how IN ('PERSON', 'ROLE', 'DEPARTMENT', 'POSITION', 'SELF', 'PUBLIC')),
    due_on       date,
    progress     integer NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    score        numeric CHECK (score BETWEEN 0 AND 100),
    completed_on date,
    completed_at timestamptz,
    last_lesson  uuid,
    extra        jsonb   NOT NULL DEFAULT '{}',
    UNIQUE (company_id, id),
    CHECK ((user_id IS NULL) <> (contact_id IS NULL)),
    CHECK ((state = 'DONE') = (completed_on IS NOT NULL)),
    FOREIGN KEY (company_id, course_id, version_id) REFERENCES learning.course_version (company_id, course_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE learning.lesson_done (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    enrolment_id uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    done_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, enrolment_id, lesson),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);

-- Everything the learner was asked is kept here: the questions, choices, order and marks of that moment.
CREATE TABLE learning.attempt (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    name         text        NOT NULL,
    enrolment_id uuid        NOT NULL,
    course_id    uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    quiz         text        NOT NULL,
    number       integer     NOT NULL CHECK (number > 0),
    state        text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'WAITING', 'MARKED')),
    rules        jsonb       NOT NULL,
    questions    jsonb       NOT NULL,
    answers      jsonb       NOT NULL DEFAULT '{}',
    answers_seq  bigint      NOT NULL DEFAULT 0,
    marks        jsonb       NOT NULL DEFAULT '{}',
    most         numeric     NOT NULL CHECK (most > 0),
    points       numeric     CHECK (points >= 0 AND points <= most),
    score        numeric     CHECK (score BETWEEN 0 AND 100),
    passed       boolean     NOT NULL DEFAULT false,
    late         boolean     NOT NULL DEFAULT false,
    started_at   timestamptz NOT NULL DEFAULT now(),
    ends_at      timestamptz,
    submitted_at timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, enrolment_id, lesson, number),
    CHECK ((state = 'OPEN') = (submitted_at IS NULL)),
    CHECK ((state = 'MARKED') = (points IS NOT NULL)),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CREATE UNIQUE INDEX one_open_attempt ON learning.attempt (company_id, enrolment_id, lesson) WHERE state = 'OPEN';
CREATE FUNCTION learning.attempt_stays() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'A quiz attempt is never removed'; END IF;
    IF (NEW.questions, NEW.rules, NEW.most) IS DISTINCT FROM (OLD.questions, OLD.rules, OLD.most) THEN RAISE EXCEPTION 'The questions of an attempt never change'; END IF;
    IF OLD.state <> 'OPEN' AND (NEW.answers, NEW.submitted_at) IS DISTINCT FROM (OLD.answers, OLD.submitted_at) THEN RAISE EXCEPTION 'Submitted answers never change'; END IF;
    IF OLD.state = 'MARKED' AND (NEW.state, NEW.marks, NEW.points, NEW.score, NEW.passed) IS DISTINCT FROM (OLD.state, OLD.marks, OLD.points, OLD.score, OLD.passed) THEN RAISE EXCEPTION 'The marks of a finished attempt never change'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER attempt_stays BEFORE UPDATE OR DELETE ON learning.attempt FOR EACH ROW EXECUTE FUNCTION learning.attempt_stays();

CREATE TABLE learning.assignment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    name         text        NOT NULL,
    enrolment_id uuid        NOT NULL,
    course_id    uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    task         text        NOT NULL,
    number       integer     NOT NULL CHECK (number > 0),
    state        text        NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'PASSED', 'AGAIN')),
    answer       text,
    files        uuid[]      NOT NULL DEFAULT '{}',
    most         numeric     NOT NULL CHECK (most > 0),
    pass         numeric     NOT NULL CHECK (pass >= 0 AND pass <= most),
    points       numeric     CHECK (points >= 0 AND points <= most),
    feedback     text,
    handed_in_at timestamptz NOT NULL DEFAULT now(),
    marked_at    timestamptz,
    marked_by_id uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, enrolment_id, lesson, number),
    CHECK ((state = 'WAITING') = (points IS NULL)),
    CHECK (state <> 'PASSED' OR points >= pass),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CREATE UNIQUE INDEX one_waiting_assignment ON learning.assignment (company_id, enrolment_id, lesson) WHERE state = 'WAITING';

CREATE TABLE learning.session (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    course_id  uuid        NOT NULL,
    -- Filled in right after the record is made, as people never see it.
    lesson     uuid,
    topic      text        NOT NULL,
    kind       text        NOT NULL CHECK (kind IN ('CLASSROOM', 'ONLINE')),
    date       date        NOT NULL,
    starts     text        NOT NULL CHECK (starts ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    minutes    integer     NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    starts_at  timestamptz NOT NULL,
    place      text,
    link       text        CHECK (link ~* '^https?://'),
    places     integer     NOT NULL CHECK (places BETWEEN 1 AND 10000),
    taken      integer     NOT NULL DEFAULT 0 CHECK (taken >= 0),
    state      text        NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'CANCELLED')),
    note       text,
    UNIQUE (company_id, id),
    CHECK (taken <= places),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CREATE TABLE learning.session_place (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    session_id   uuid        NOT NULL,
    enrolment_id uuid        NOT NULL,
    state        text        NOT NULL DEFAULT 'BOOKED' CHECK (state IN ('BOOKED', 'CAME', 'MISSED')),
    booked_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, session_id, enrolment_id),
    FOREIGN KEY (company_id, session_id) REFERENCES learning.session (company_id, id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);

CREATE TABLE learning.certificate (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL,
    enrolment_id uuid NOT NULL,
    course_id    uuid NOT NULL,
    user_id      uuid REFERENCES platform.app_user,
    contact_id   uuid,
    learner      text NOT NULL,
    course       text NOT NULL,
    issued_on    date NOT NULL,
    expires_on   date CHECK (expires_on > issued_on),
    state        text NOT NULL DEFAULT 'VALID' CHECK (state IN ('VALID', 'WITHDRAWN')),
    code         text NOT NULL CHECK (code ~ '^[0-9A-HJKMNP-TV-Z]{16}$'),
    UNIQUE (company_id, id),
    UNIQUE (company_id, enrolment_id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
-- The last guard: whatever the code does, nobody gets a certificate for a course that is not finished.
CREATE FUNCTION learning.only_when_done() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM learning.enrolment WHERE company_id = NEW.company_id AND id = NEW.enrolment_id AND state = 'DONE') THEN
        RAISE EXCEPTION 'A certificate needs a finished course';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER only_when_done BEFORE INSERT ON learning.certificate FOR EACH ROW EXECUTE FUNCTION learning.only_when_done();

CREATE TABLE learning.feedback (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    enrolment_id uuid        NOT NULL,
    stars        integer     NOT NULL CHECK (stars BETWEEN 1 AND 5),
    text         text,
    given_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, enrolment_id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);

-- Kept in parts of equal size, so a long video can be sent in pieces and read from any place.
CREATE TABLE learning.file (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    course_id    uuid,
    enrolment_id uuid,
    name         text        NOT NULL,
    content_type text        NOT NULL,
    size         bigint      NOT NULL CHECK (size > 0),
    part_size    integer     NOT NULL CHECK (part_size > 0),
    parts        uuid[]      NOT NULL DEFAULT '{}',
    ready        boolean     NOT NULL DEFAULT false,
    user_id      uuid REFERENCES platform.app_user,
    created_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    CHECK ((course_id IS NULL) <> (enrolment_id IS NULL)),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);

-- Private links of outside learners. Only a hash is kept, so each email makes a link of its own and older ones keep working.
CREATE TABLE learning.link (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    contact_id uuid        NOT NULL,
    token_hash bytea       NOT NULL UNIQUE,
    made_at    timestamptz NOT NULL DEFAULT now(),
    ends_at    timestamptz NOT NULL,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE learning.registration (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    course_id    uuid        NOT NULL,
    name         text        NOT NULL,
    email        text        NOT NULL,
    token_hash   bytea       NOT NULL UNIQUE,
    asked_at     timestamptz NOT NULL DEFAULT now(),
    ends_at      timestamptz NOT NULL,
    confirmed_at timestamptz,
    enrolment_id uuid,
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
-- Each date is told once. A changed date is a new one.
CREATE TABLE learning.reminder (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    enrolment_id uuid NOT NULL,
    kind         text NOT NULL CHECK (kind IN ('BEFORE', 'AFTER')),
    due_on       date NOT NULL,
    UNIQUE (company_id, enrolment_id, kind, due_on),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['course', 'bank', 'question', 'enrolment', 'session', 'attempt', 'assignment', 'certificate'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'learning.' || t);
    END LOOP;
    FOREACH t IN ARRAY ARRAY['settings', 'course', 'course_need', 'course_draft', 'course_version', 'bank', 'question', 'question_choice', 'enrolment', 'lesson_done', 'attempt', 'assignment',
                             'session', 'session_place', 'certificate', 'feedback', 'file', 'link', 'registration', 'reminder'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'learning.' || t);
    END LOOP;
END $$;

CREATE INDEX ON learning.course USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON learning.question USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON learning.enrolment USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON learning.course_need (company_id, parent_id);
CREATE INDEX ON learning.question (company_id, bank_id);
CREATE INDEX ON learning.question_choice (company_id, parent_id);
CREATE INDEX ON learning.enrolment (company_id, course_id, state);
CREATE INDEX ON learning.enrolment (company_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX ON learning.enrolment (company_id, contact_id) WHERE contact_id IS NOT NULL;
CREATE INDEX ON learning.enrolment (company_id, due_on) WHERE state = 'ACTIVE';
CREATE INDEX ON learning.attempt (company_id, course_id, state);
CREATE INDEX ON learning.assignment (company_id, course_id, state);
CREATE INDEX ON learning.session (company_id, course_id, starts_at);
CREATE INDEX ON learning.session_place (company_id, enrolment_id);
CREATE INDEX ON learning.certificate (company_id, contact_id) WHERE contact_id IS NOT NULL;
CREATE INDEX ON learning.certificate (company_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX ON learning.file (company_id, course_id) WHERE course_id IS NOT NULL;
CREATE INDEX ON learning.file (company_id, enrolment_id) WHERE enrolment_id IS NOT NULL;
CREATE INDEX ON learning.link (company_id, contact_id);
CREATE INDEX ON learning.registration (company_id, email, asked_at);
