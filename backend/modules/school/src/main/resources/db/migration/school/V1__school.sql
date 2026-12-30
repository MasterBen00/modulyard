CALL platform.open_module_schema('school');
CREATE TABLE school.settings (
    company_id   uuid PRIMARY KEY REFERENCES platform.company,
    apply_open   boolean NOT NULL DEFAULT false,
    note         text,
    lesson_days  text    NOT NULL DEFAULT 'MONDAY,TUESDAY,WEDNESDAY,THURSDAY,FRIDAY',
    by_lesson    boolean NOT NULL DEFAULT false,
    tell_absent  boolean NOT NULL DEFAULT true,
    show_marks   boolean NOT NULL DEFAULT true,
    show_place   boolean NOT NULL DEFAULT false,
    pass_percent numeric NOT NULL DEFAULT 40 CHECK (pass_percent BETWEEN 0 AND 100),
    charge_day   integer NOT NULL DEFAULT 1 CHECK (charge_day BETWEEN 1 AND 28),
    auto_charge  boolean NOT NULL DEFAULT false,
    auto_invoice boolean NOT NULL DEFAULT false,
    second_child numeric NOT NULL DEFAULT 0 CHECK (second_child BETWEEN 0 AND 100),
    third_child  numeric NOT NULL DEFAULT 0 CHECK (third_child BETWEEN 0 AND 100)
);
CREATE TABLE school.year (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), first_day date NOT NULL, last_day date NOT NULL, CHECK (last_day > first_day),
    UNIQUE (company_id, id)
);
CREATE TABLE school.term (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''), first_day date NOT NULL, last_day date NOT NULL, weight numeric NOT NULL DEFAULT 1 CHECK (weight >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES school.year (company_id, id) ON DELETE CASCADE
);
CREATE TABLE school.holiday (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), first_day date NOT NULL, last_day date NOT NULL, CHECK (last_day >= first_day),
    UNIQUE (company_id, id)
);
CREATE TABLE school.period (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), starts text NOT NULL, ends text NOT NULL, kind text NOT NULL DEFAULT 'LESSON' CHECK (kind IN ('LESSON', 'BREAK')),
    UNIQUE (company_id, id)
);
CREATE TABLE school.subject (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), code text, area text, colour text, note text,
    UNIQUE (company_id, id)
);
CREATE TABLE school.scale (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), standard boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CREATE TABLE school.scale_step (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    least numeric NOT NULL CHECK (least BETWEEN 0 AND 100), grade text NOT NULL, points numeric, words text,
    FOREIGN KEY (company_id, parent_id) REFERENCES school.scale (company_id, id) ON DELETE CASCADE
);
CREATE TABLE school.fee_plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), note text,
    UNIQUE (company_id, id)
);
CREATE TABLE school.fee_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    text text NOT NULL, amount numeric NOT NULL CHECK (amount >= 0), every text NOT NULL CHECK (every IN ('ONCE', 'YEAR', 'TERM', 'MONTH')), item_id uuid, less boolean NOT NULL DEFAULT true,
    FOREIGN KEY (company_id, parent_id) REFERENCES school.fee_plan (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE school.level (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), place integer NOT NULL DEFAULT 0, next_id uuid, scale_id uuid, fee_plan_id uuid, open boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, next_id) REFERENCES school.level (company_id, id), FOREIGN KEY (company_id, scale_id) REFERENCES school.scale (company_id, id), FOREIGN KEY (company_id, fee_plan_id) REFERENCES school.fee_plan (company_id, id)
);
CREATE TABLE school.class (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), year_id uuid NOT NULL, level_id uuid NOT NULL, teacher_id uuid, room text, seats integer CHECK (seats > 0), note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, year_id) REFERENCES school.year (company_id, id), FOREIGN KEY (company_id, level_id) REFERENCES school.level (company_id, id)
);
-- A subject that somebody teaches to a class. A split one is taught beside others, such as two languages at the same time.
CREATE TABLE school.course (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), class_id uuid NOT NULL, subject_id uuid NOT NULL, teacher_id uuid, lessons integer NOT NULL DEFAULT 1 CHECK (lessons BETWEEN 0 AND 60), room text, weight numeric NOT NULL DEFAULT 1 CHECK (weight >= 0), split boolean NOT NULL DEFAULT false, book text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, class_id) REFERENCES school.class (company_id, id), FOREIGN KEY (company_id, subject_id) REFERENCES school.subject (company_id, id)
);
-- One lesson of the week.
CREATE TABLE school.slot (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    course_id uuid NOT NULL, class_id uuid NOT NULL, year_id uuid NOT NULL, day text NOT NULL CHECK (day IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')), period_id uuid NOT NULL, teacher_id uuid, room text, split boolean NOT NULL,
    UNIQUE (company_id, id), UNIQUE (company_id, course_id, day, period_id), FOREIGN KEY (company_id, course_id) REFERENCES school.course (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, class_id) REFERENCES school.class (company_id, id), FOREIGN KEY (company_id, year_id) REFERENCES school.year (company_id, id), FOREIGN KEY (company_id, period_id) REFERENCES school.period (company_id, id)
);
CREATE TABLE school.student (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), number text NOT NULL, known_as text, born date, sex text CHECK (sex IN ('GIRL', 'BOY', 'OTHER')), photo uuid, state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'LEFT', 'FINISHED')), joined_on date, left_on date, left_why text, email text, phone text, address text, nationality text, language text, health text, needs text, doctor text, before_school text, note text,
    UNIQUE (company_id, id)
);
CREATE TABLE school.guardian (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    contact_id uuid NOT NULL, relation text NOT NULL CHECK (relation IN ('MOTHER', 'FATHER', 'GRANDPARENT', 'GUARDIAN', 'OTHER')), lives_with boolean NOT NULL DEFAULT true, collects boolean NOT NULL DEFAULT true, news boolean NOT NULL DEFAULT true,
    FOREIGN KEY (company_id, parent_id) REFERENCES school.student (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
-- A student in a class for one year. Attendance, marks and the bill of the year hang on it, so an old year never changes.
CREATE TABLE school.enrolment (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), student_id uuid NOT NULL, class_id uuid NOT NULL, year_id uuid NOT NULL, roll integer CHECK (roll > 0), starts_on date NOT NULL, ends_on date, state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'LEFT', 'DONE')), payer_id uuid, fee_plan_id uuid, percent numeric CHECK (percent BETWEEN 0 AND 100), percent_why text, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id), FOREIGN KEY (company_id, class_id) REFERENCES school.class (company_id, id), FOREIGN KEY (company_id, year_id) REFERENCES school.year (company_id, id), FOREIGN KEY (company_id, payer_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fee_plan_id) REFERENCES school.fee_plan (company_id, id)
);
CREATE TABLE school.application (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), number text NOT NULL, born date, sex text CHECK (sex IN ('GIRL', 'BOY', 'OTHER')), level_id uuid NOT NULL, year_id uuid, parent_name text NOT NULL, email text, phone text, relation text NOT NULL DEFAULT 'GUARDIAN' CHECK (relation IN ('MOTHER', 'FATHER', 'GRANDPARENT', 'GUARDIAN', 'OTHER')), address text, before_school text, wishes text, health text, state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'INVITED', 'WAITING', 'OFFERED', 'ACCEPTED', 'REFUSED', 'WITHDRAWN', 'ENROLLED')), meet_at timestamptz, score numeric, online boolean NOT NULL DEFAULT false, answer_by date, contact_id uuid, student_id uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, level_id) REFERENCES school.level (company_id, id), FOREIGN KEY (company_id, year_id) REFERENCES school.year (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id)
);
CREATE TABLE school.absence (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), student_id uuid NOT NULL, first_day date NOT NULL, last_day date NOT NULL, reason text NOT NULL CHECK (reason IN ('ILL', 'DOCTOR', 'FAMILY', 'TRIP', 'OTHER')), text text, online boolean NOT NULL DEFAULT false, state text NOT NULL DEFAULT 'FINE' CHECK (state IN ('ASKED', 'FINE', 'REFUSED')), CHECK (last_day >= first_day),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id)
);
CREATE TABLE school.attendance (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    enrolment_id uuid NOT NULL, date date NOT NULL, period_id uuid, state text NOT NULL CHECK (state IN ('HERE', 'LATE', 'ABSENT', 'EXCUSED')), minutes integer CHECK (minutes BETWEEN 1 AND 600), note text, by_id uuid, at timestamptz NOT NULL DEFAULT now(), told_at timestamptz,
    UNIQUE NULLS NOT DISTINCT (company_id, enrolment_id, date, period_id), FOREIGN KEY (company_id, enrolment_id) REFERENCES school.enrolment (company_id, id), FOREIGN KEY (company_id, period_id) REFERENCES school.period (company_id, id)
);
CREATE TABLE school.exam (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), course_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('TEST', 'EXAM', 'HOMEWORK', 'PROJECT', 'ORAL')), date date NOT NULL, time text, room text, most numeric NOT NULL CHECK (most > 0), weight numeric NOT NULL DEFAULT 1 CHECK (weight >= 0), about text, published boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, course_id) REFERENCES school.course (company_id, id)
);
CREATE TABLE school.mark (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    exam_id uuid NOT NULL, enrolment_id uuid NOT NULL, points numeric CHECK (points >= 0), missed boolean NOT NULL DEFAULT false, remark text, by_id uuid, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, exam_id, enrolment_id), FOREIGN KEY (company_id, exam_id) REFERENCES school.exam (company_id, id), FOREIGN KEY (company_id, enrolment_id) REFERENCES school.enrolment (company_id, id)
);
CREATE TABLE school.report_card (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), enrolment_id uuid NOT NULL, term text NOT NULL, first_day date NOT NULL, last_day date NOT NULL, average numeric, grade text, passed boolean, place integer, out_of integer, days_absent integer NOT NULL DEFAULT 0, days_late integer NOT NULL DEFAULT 0, remark text, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PUBLISHED')), published_at timestamptz,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, enrolment_id) REFERENCES school.enrolment (company_id, id)
);
CREATE TABLE school.card_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    subject text NOT NULL, percent numeric, grade text, teacher text, remark text,
    FOREIGN KEY (company_id, parent_id) REFERENCES school.report_card (company_id, id) ON DELETE CASCADE
);
CREATE TABLE school.homework (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), course_id uuid NOT NULL, given_on date NOT NULL, due_on date NOT NULL, text text, file uuid, answer boolean NOT NULL DEFAULT false, CHECK (due_on >= given_on),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, course_id) REFERENCES school.course (company_id, id)
);
CREATE TABLE school.hand_in (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    homework_id uuid NOT NULL, enrolment_id uuid NOT NULL, text text, at timestamptz, state text NOT NULL DEFAULT 'IN' CHECK (state IN ('IN', 'GOOD', 'AGAIN', 'MISSING')), comment text,
    UNIQUE (company_id, homework_id, enrolment_id), FOREIGN KEY (company_id, homework_id) REFERENCES school.homework (company_id, id), FOREIGN KEY (company_id, enrolment_id) REFERENCES school.enrolment (company_id, id)
);
CREATE TABLE school.behaviour (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), student_id uuid NOT NULL, date date NOT NULL, kind text NOT NULL CHECK (kind IN ('PRAISE', 'CONCERN', 'INCIDENT', 'TALK')), points integer NOT NULL DEFAULT 0 CHECK (points BETWEEN -100 AND 100), text text, share boolean NOT NULL DEFAULT false, next_on date, done boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id)
);
CREATE TABLE school.notice (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), date date NOT NULL, text text NOT NULL, file uuid, class_id uuid, level_id uuid, question text, answer_by date, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT')), sent_at timestamptz,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, class_id) REFERENCES school.class (company_id, id), FOREIGN KEY (company_id, level_id) REFERENCES school.level (company_id, id)
);
CREATE TABLE school.answer (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    notice_id uuid NOT NULL, student_id uuid NOT NULL, contact_id uuid, yes boolean NOT NULL, text text, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, notice_id, student_id), FOREIGN KEY (company_id, notice_id) REFERENCES school.notice (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE school.letter (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), number text NOT NULL, student_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('ENROLLED', 'LEAVING', 'CHARACTER', 'OTHER')), date date NOT NULL, text text NOT NULL,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id)
);
CREATE TABLE school.away (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), member_id uuid NOT NULL, first_day date NOT NULL, last_day date NOT NULL, note text, CHECK (last_day >= first_day),
    UNIQUE (company_id, id)
);
-- A lesson of one day that somebody else gives, or that does not happen.
CREATE TABLE school.cover (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    slot_id uuid NOT NULL, date date NOT NULL, teacher_id uuid, cancelled boolean NOT NULL DEFAULT false, room text, note text,
    UNIQUE (company_id, slot_id, date), FOREIGN KEY (company_id, slot_id) REFERENCES school.slot (company_id, id) ON DELETE CASCADE
);
-- The address of the page of a family or a student.
CREATE TABLE school.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    contact_id uuid, student_id uuid, key uuid NOT NULL DEFAULT gen_random_uuid(), sent_at timestamptz,
    CHECK ((contact_id IS NULL) <> (student_id IS NULL)), UNIQUE (company_id, key), UNIQUE NULLS NOT DISTINCT (company_id, contact_id, student_id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, student_id) REFERENCES school.student (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['year', 'holiday', 'period', 'subject', 'scale', 'fee_plan', 'level', 'class', 'course', 'student', 'enrolment', 'application', 'absence', 'exam', 'report_card', 'homework', 'behaviour', 'notice', 'letter', 'away'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'school.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'school' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'school.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'school' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON school.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_teacher_at_a_time ON school.slot (company_id, year_id, day, period_id, teacher_id) WHERE teacher_id IS NOT NULL;
CREATE UNIQUE INDEX one_class_in_a_room ON school.slot (company_id, year_id, day, period_id, lower(room)) WHERE room IS NOT NULL;
CREATE UNIQUE INDEX one_lesson_of_a_class ON school.slot (company_id, class_id, day, period_id) WHERE NOT split;
CREATE UNIQUE INDEX one_class_a_year ON school.enrolment (company_id, student_id, year_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_number_in_a_class ON school.enrolment (company_id, class_id, roll) WHERE archived_at IS NULL AND roll IS NOT NULL;
CREATE UNIQUE INDEX one_card_a_term ON school.report_card (company_id, enrolment_id, first_day, last_day) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_standard_scale ON school.scale (company_id) WHERE standard AND archived_at IS NULL;
CREATE INDEX ON school.enrolment (company_id, class_id);
CREATE INDEX ON school.enrolment (company_id, payer_id);
CREATE INDEX ON school.class (company_id, year_id);
CREATE INDEX ON school.course (company_id, class_id);
CREATE INDEX ON school.course (company_id, teacher_id);
CREATE INDEX ON school.exam (company_id, course_id, date);
CREATE INDEX ON school.mark (company_id, enrolment_id);
CREATE INDEX ON school.homework (company_id, course_id, due_on);
CREATE INDEX ON school.hand_in (company_id, enrolment_id);
CREATE INDEX ON school.attendance (company_id, date, state);
CREATE INDEX ON school.behaviour (company_id, student_id, date);
CREATE INDEX ON school.absence (company_id, student_id, first_day);
CREATE INDEX ON school.notice (company_id, date);
CREATE INDEX ON school.cover (company_id, date);
CREATE INDEX ON school.away (company_id, first_day, last_day);
CREATE INDEX ON school.application (company_id, state);
CREATE INDEX ON school.answer (company_id, student_id);
CREATE INDEX ON school.letter (company_id, student_id);
CREATE INDEX ON school.guardian (company_id, contact_id);
CREATE INDEX ON school.slot (company_id, class_id);
CREATE INDEX ON school.report_card (company_id, last_day);
