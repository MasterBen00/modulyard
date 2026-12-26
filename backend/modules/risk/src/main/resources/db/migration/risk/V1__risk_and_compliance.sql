CALL platform.open_module_schema('risk');

CREATE TABLE risk.settings (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL UNIQUE REFERENCES platform.company,
    medium_from   integer NOT NULL DEFAULT 5,
    high_from     integer NOT NULL DEFAULT 10,
    extreme_from  integer NOT NULL DEFAULT 15,
    alert_user_id uuid    REFERENCES platform.app_user,
    CHECK (1 < medium_from AND medium_from < high_from AND high_from < extreme_from AND extreme_from <= 25)
);

-- What the law, a buyer or the company itself asks. The words are the company's own: none are built in.
CREATE TABLE risk.requirement (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    source       text NOT NULL CHECK (source IN ('LAW', 'BUYER', 'STANDARD', 'COMPANY')),
    reference    text,
    url          text,
    asked_by_id  uuid,
    detail       text,
    assignee_id  uuid REFERENCES platform.app_user,
    state        text NOT NULL DEFAULT 'UNKNOWN' CHECK (state IN ('UNKNOWN', 'MET', 'PARTLY', 'NOT_MET')),
    state_note   text,
    review_on    date,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, asked_by_id) REFERENCES contacts.contact (company_id, id)
);

CREATE TABLE risk.licence (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    kind           text    NOT NULL CHECK (kind IN ('LICENCE', 'PERMIT', 'INSURANCE', 'CERTIFICATE')),
    number         text,
    issuer_id      uuid,
    branch_id      uuid,
    requirement_id uuid,
    assignee_id    uuid    REFERENCES platform.app_user,
    valid_from     date,
    valid_until    date,
    days_before    integer NOT NULL DEFAULT 60 CHECK (days_before BETWEEN 1 AND 730),
    state          text    NOT NULL DEFAULT 'VALID' CHECK (state IN ('VALID', 'RENEWING', 'ENDED')),
    note           text,
    CHECK (valid_until >= valid_from),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, issuer_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);
CREATE TABLE risk.licence_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.licence (company_id, id) ON DELETE CASCADE
);

CREATE TABLE risk.control (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    kind        text NOT NULL CHECK (kind IN ('PREVENT', 'DETECT', 'REPAIR')),
    works       text NOT NULL DEFAULT 'UNKNOWN' CHECK (works IN ('UNKNOWN', 'WELL', 'PARTLY', 'NOT')),
    assignee_id uuid REFERENCES platform.app_user,
    detail      text,
    UNIQUE (company_id, id)
);

CREATE TABLE risk.checklist (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    about       text,
    UNIQUE (company_id, id)
);
CREATE TABLE risk.checklist_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    section    text,
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    kind       text    NOT NULL DEFAULT 'CHECK' CHECK (kind IN ('CHECK', 'NUMBER', 'TEXT')),
    unit       text,
    lowest     numeric,
    highest    numeric,
    critical   boolean NOT NULL DEFAULT false,
    photo      boolean NOT NULL DEFAULT false,
    CHECK (highest >= lowest),
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.checklist (company_id, id) ON DELETE CASCADE
);

-- Work that comes back. Each time it is due is a task of its own, so a missed one stays visible.
CREATE TABLE risk.duty (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    requirement_id uuid,
    control_id     uuid,
    checklist_id   uuid,
    assignee_id    uuid    NOT NULL REFERENCES platform.app_user,
    every          integer NOT NULL CHECK (every BETWEEN 1 AND 1000),
    every_unit     text    NOT NULL CHECK (every_unit IN ('DAY', 'WEEK', 'MONTH', 'YEAR')),
    start_on       date    NOT NULL,
    next_on        date    NOT NULL,
    days_before    integer NOT NULL DEFAULT 0 CHECK (days_before BETWEEN 0 AND 365),
    count_from     text    NOT NULL DEFAULT 'FIXED' CHECK (count_from IN ('DONE', 'FIXED')),
    proof_needed   boolean NOT NULL DEFAULT true,
    instructions   text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id),
    FOREIGN KEY (company_id, control_id) REFERENCES risk.control (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES risk.checklist (company_id, id)
);
CREATE TABLE risk.task (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    duty_id        uuid    NOT NULL,
    assignee_id    uuid    REFERENCES platform.app_user,
    due_on         date    NOT NULL,
    state          text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'EXCUSED')),
    proof_needed   boolean NOT NULL,
    instructions   text,
    done_by_id     uuid    REFERENCES platform.app_user,
    done_at        timestamptz,
    result         text,
    excused_by_id  uuid    REFERENCES platform.app_user,
    excuse         text,
    UNIQUE (company_id, id),
    CONSTRAINT one_task_for_each_time_it_is_due UNIQUE (company_id, duty_id, due_on),
    CONSTRAINT done_has_a_person CHECK ((state = 'DONE') = (done_by_id IS NOT NULL AND done_at IS NOT NULL)),
    CONSTRAINT excused_has_a_person_and_reason CHECK ((state = 'EXCUSED') = (excused_by_id IS NOT NULL AND coalesce(btrim(excuse), '') <> '')),
    FOREIGN KEY (company_id, duty_id) REFERENCES risk.duty (company_id, id)
);

CREATE TABLE risk.audit (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    scope        text,
    starts_on    date NOT NULL,
    ends_on      date,
    assignee_id  uuid REFERENCES platform.app_user,
    checklist_id uuid,
    state        text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'RUNNING', 'REPORTED')),
    conclusion   text,
    reported_at  timestamptz,
    reported_by_id uuid REFERENCES platform.app_user,
    CHECK (ends_on >= starts_on),
    CHECK ((state = 'REPORTED') = (reported_at IS NOT NULL)),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, checklist_id) REFERENCES risk.checklist (company_id, id)
);

-- The questions are copied when it is made, so a later change of the checklist changes nothing here.
CREATE TABLE risk.inspection (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    checklist_id uuid    NOT NULL,
    place        text,
    branch_id    uuid,
    due_on       date    NOT NULL,
    assignee_id  uuid    REFERENCES platform.app_user,
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'CANCELLED')),
    task_id      uuid,
    audit_id     uuid,
    note         text,
    done_by_id   uuid    REFERENCES platform.app_user,
    done_at      timestamptz,
    good         integer NOT NULL DEFAULT 0,
    bad          integer NOT NULL DEFAULT 0,
    critical_bad integer NOT NULL DEFAULT 0,
    score        numeric CHECK (score BETWEEN 0 AND 100),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'DONE') = (done_by_id IS NOT NULL AND done_at IS NOT NULL)),
    CHECK (critical_bad <= bad),
    FOREIGN KEY (company_id, checklist_id) REFERENCES risk.checklist (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, task_id) REFERENCES risk.task (company_id, id),
    FOREIGN KEY (company_id, audit_id) REFERENCES risk.audit (company_id, id)
);
CREATE UNIQUE INDEX one_inspection_for_a_task ON risk.inspection (company_id, task_id) WHERE state <> 'CANCELLED';
CREATE UNIQUE INDEX one_inspection_for_an_audit ON risk.inspection (company_id, audit_id) WHERE state <> 'CANCELLED';
CREATE TABLE risk.inspection_answer (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    inspection_id uuid    NOT NULL,
    position      integer NOT NULL,
    section       text,
    text          text    NOT NULL,
    kind          text    NOT NULL CHECK (kind IN ('CHECK', 'NUMBER', 'TEXT')),
    unit          text,
    lowest        numeric,
    highest       numeric,
    critical      boolean NOT NULL,
    photo         boolean NOT NULL,
    answer        text    CHECK (answer IN ('GOOD', 'BAD', 'SKIP')),
    number        numeric,
    note          text,
    answered_at   timestamptz,
    answered_by   uuid    REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, inspection_id, position),
    FOREIGN KEY (company_id, inspection_id) REFERENCES risk.inspection (company_id, id)
);

CREATE TABLE risk.finding (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    number         text NOT NULL,
    title          text NOT NULL CHECK (btrim(title) <> ''),
    audit_id       uuid NOT NULL,
    requirement_id uuid,
    kind           text NOT NULL CHECK (kind IN ('MAJOR', 'MINOR', 'IDEA', 'GOOD')),
    detail         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, audit_id) REFERENCES risk.audit (company_id, id),
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);

CREATE TABLE risk.incident (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    number          text    NOT NULL,
    title           text    NOT NULL CHECK (btrim(title) <> ''),
    kind            text    NOT NULL CHECK (kind IN ('ACCIDENT', 'INCIDENT', 'NEAR_MISS')),
    severity        text    NOT NULL CHECK (severity IN ('SMALL', 'MEDIUM', 'SERIOUS', 'VERY_SERIOUS')),
    state           text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'INVESTIGATING', 'CLOSED')),
    happened_at     timestamptz NOT NULL,
    place           text,
    branch_id       uuid,
    detail          text,
    done_at_once    text,
    hurt            boolean NOT NULL DEFAULT false,
    assignee_id     uuid    REFERENCES platform.app_user,
    cause_kind      text    CHECK (cause_kind IN ('PEOPLE', 'EQUIPMENT', 'WAY_OF_WORKING', 'MATERIAL', 'SURROUNDINGS', 'MANAGEMENT')),
    cause           text,
    lesson          text,
    told_on         date,
    told_note       text,
    closed_at       timestamptz,
    closed_by_id    uuid    REFERENCES platform.app_user,
    CONSTRAINT closed_has_a_cause CHECK (state <> 'CLOSED' OR (btrim(cause) <> '' AND closed_at IS NOT NULL AND closed_by_id IS NOT NULL)),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE risk.incident_why (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.incident (company_id, id) ON DELETE CASCADE
);
CREATE TABLE risk.incident_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    relation   text    CHECK (relation IN ('STAFF', 'CONTRACTOR', 'VISITOR', 'OTHER')),
    injury     text,
    treatment  text    CHECK (treatment IN ('NONE', 'FIRST_AID', 'DOCTOR', 'HOSPITAL')),
    days_away  integer CHECK (days_away >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.incident (company_id, id) ON DELETE CASCADE
);

CREATE TABLE risk.risk (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    category     text    NOT NULL CHECK (category IN ('SAFETY', 'LEGAL', 'MONEY', 'OPERATIONS', 'PEOPLE', 'TECHNOLOGY', 'MARKET', 'OTHER')),
    cause        text,
    consequence  text,
    assignee_id  uuid    REFERENCES platform.app_user,
    chance       integer NOT NULL CHECK (chance BETWEEN 1 AND 5),
    effect       integer NOT NULL CHECK (effect BETWEEN 1 AND 5),
    chance_now   integer NOT NULL CHECK (chance_now BETWEEN 1 AND 5),
    effect_now   integer NOT NULL CHECK (effect_now BETWEEN 1 AND 5),
    score        integer NOT NULL,
    level        text    NOT NULL CHECK (level IN ('LOW', 'MEDIUM', 'HIGH', 'EXTREME')),
    answer       text    NOT NULL CHECK (answer IN ('REDUCE', 'SHARE', 'AVOID', 'ACCEPT')),
    review_every integer NOT NULL DEFAULT 6 CHECK (review_every BETWEEN 1 AND 60),
    review_on    date    NOT NULL,
    note         text,
    CONSTRAINT score_is_chance_times_effect CHECK (score = chance_now * effect_now),
    CONSTRAINT controls_never_make_it_worse CHECK (chance_now <= chance AND effect_now <= effect),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number)
);
CREATE TABLE risk.risk_control (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    control_id uuid    NOT NULL,
    note       text,
    UNIQUE (company_id, parent_id, control_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.risk (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, control_id) REFERENCES risk.control (company_id, id)
);
-- Every score a risk ever had, with who gave it and why.
CREATE TABLE risk.rating (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    risk_id    uuid    NOT NULL,
    chance     integer NOT NULL,
    effect     integer NOT NULL,
    chance_now integer NOT NULL,
    effect_now integer NOT NULL,
    level      text    NOT NULL,
    note       text,
    rated_by   uuid    REFERENCES platform.app_user,
    rated_at   timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, risk_id) REFERENCES risk.risk (company_id, id)
);

CREATE TABLE risk.action (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL,
    title          text    NOT NULL CHECK (btrim(title) <> ''),
    kind           text    NOT NULL CHECK (kind IN ('CORRECT', 'PREVENT')),
    priority       text    NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    state          text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'CLOSED', 'CANCELLED')),
    detail         text,
    assignee_id    uuid    REFERENCES platform.app_user,
    due_on         date    NOT NULL,
    incident_id    uuid,
    finding_id     uuid,
    inspection_id  uuid,
    risk_id        uuid,
    requirement_id uuid,
    result         text,
    done_by_id     uuid    REFERENCES platform.app_user,
    done_at        timestamptz,
    check_on       date,
    checked_by_id  uuid    REFERENCES platform.app_user,
    checked_at     timestamptz,
    check_note     text,
    times_failed   integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CONSTRAINT one_reason CHECK (num_nonnulls(incident_id, finding_id, inspection_id, risk_id, requirement_id) <= 1),
    CONSTRAINT done_has_a_person CHECK (state NOT IN ('DONE', 'CLOSED') OR (done_by_id IS NOT NULL AND btrim(result) <> '')),
    CONSTRAINT someone_else_checked CHECK (state <> 'CLOSED' OR (checked_by_id IS NOT NULL AND checked_by_id <> done_by_id AND checked_by_id IS DISTINCT FROM assignee_id AND btrim(check_note) <> '')),
    FOREIGN KEY (company_id, incident_id) REFERENCES risk.incident (company_id, id),
    FOREIGN KEY (company_id, finding_id) REFERENCES risk.finding (company_id, id),
    FOREIGN KEY (company_id, inspection_id) REFERENCES risk.inspection (company_id, id),
    FOREIGN KEY (company_id, risk_id) REFERENCES risk.risk (company_id, id),
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);

-- Files that prove something. The contents are kept with the other files of the app.
CREATE TABLE risk.proof (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid   NOT NULL REFERENCES platform.company,
    record_type text   NOT NULL,
    record_id   uuid   NOT NULL,
    answer_id   uuid,
    name        text   NOT NULL,
    type        text   NOT NULL,
    size        bigint NOT NULL CHECK (size > 0),
    sha256      text   NOT NULL,
    note        text,
    added_by    uuid   NOT NULL REFERENCES platform.app_user,
    added_at    timestamptz NOT NULL DEFAULT now(),
    taken_at    timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, answer_id) REFERENCES risk.inspection_answer (company_id, id)
);
-- Each time a licence was valid, from the first renewal on. Only the first one can be without proof.
CREATE TABLE risk.licence_period (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    licence_id  uuid NOT NULL,
    number      text,
    valid_from  date,
    valid_until date,
    proof_id    uuid,
    renewed_by  uuid NOT NULL REFERENCES platform.app_user,
    renewed_at  timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, licence_id) REFERENCES risk.licence (company_id, id),
    FOREIGN KEY (company_id, proof_id) REFERENCES risk.proof (company_id, id)
);

-- One message about each thing, also when the daily work runs twice.
CREATE TABLE risk.reminder (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    record_id  uuid NOT NULL,
    kind       text NOT NULL,
    due_on     date NOT NULL,
    UNIQUE (company_id, record_id, kind, due_on)
);

-- The last defence, for code that forgets to ask first: a finished inspection stays as it was.
CREATE FUNCTION risk.keep_answers() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT state FROM risk.inspection WHERE id = OLD.inspection_id) <> 'OPEN' THEN
        RAISE EXCEPTION 'the answers of a finished inspection cannot be changed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER keep_answers BEFORE UPDATE ON risk.inspection_answer FOR EACH ROW EXECUTE FUNCTION risk.keep_answers();
CREATE FUNCTION risk.keep_inspection() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state <> 'DONE' OR (NEW.good, NEW.bad, NEW.critical_bad, NEW.score, NEW.done_by_id, NEW.done_at) IS DISTINCT FROM (OLD.good, OLD.bad, OLD.critical_bad, OLD.score, OLD.done_by_id, OLD.done_at) THEN
        RAISE EXCEPTION 'the result of a finished inspection cannot be changed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER keep_inspection BEFORE UPDATE ON risk.inspection FOR EACH ROW WHEN (OLD.state = 'DONE') EXECUTE FUNCTION risk.keep_inspection();
CREATE FUNCTION risk.keep_findings() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT state FROM risk.audit WHERE id = NEW.audit_id) = 'REPORTED' AND (TG_OP = 'INSERT' OR (NEW.audit_id, NEW.title, NEW.kind, NEW.detail, NEW.requirement_id) IS DISTINCT FROM (OLD.audit_id, OLD.title, OLD.kind, OLD.detail, OLD.requirement_id)) THEN
        RAISE EXCEPTION 'the findings of a reported audit cannot be changed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER keep_findings BEFORE INSERT OR UPDATE ON risk.finding FOR EACH ROW EXECUTE FUNCTION risk.keep_findings();

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['requirement', 'licence', 'control', 'checklist', 'duty', 'task', 'audit', 'inspection', 'finding', 'incident', 'risk', 'action'] LOOP
        CALL platform.make_record_table(('risk.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'risk' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('risk.' || name)::regclass);
    END LOOP;
END $$;
-- Proof and history are only ever added to.
REVOKE UPDATE, DELETE ON risk.proof, risk.licence_period, risk.rating FROM modulyard_app;
REVOKE DELETE ON risk.task, risk.inspection, risk.inspection_answer, risk.finding, risk.action, risk.audit, risk.incident FROM modulyard_app;

CREATE INDEX ON risk.licence (company_id, valid_until);
CREATE INDEX ON risk.licence (company_id, requirement_id) WHERE requirement_id IS NOT NULL;
CREATE INDEX ON risk.licence_step (company_id, parent_id);
CREATE INDEX ON risk.licence_period (company_id, licence_id);
CREATE INDEX ON risk.checklist_line (company_id, parent_id);
CREATE INDEX ON risk.duty (company_id, next_on);
CREATE INDEX ON risk.duty (company_id, requirement_id) WHERE requirement_id IS NOT NULL;
CREATE INDEX ON risk.duty (company_id, control_id) WHERE control_id IS NOT NULL;
CREATE INDEX ON risk.task (company_id, state, due_on);
CREATE INDEX ON risk.inspection (company_id, state, due_on);
CREATE INDEX ON risk.inspection (company_id, assignee_id) WHERE state = 'OPEN';
CREATE INDEX ON risk.finding (company_id, audit_id);
CREATE INDEX ON risk.incident (company_id, happened_at);
CREATE INDEX ON risk.incident_why (company_id, parent_id);
CREATE INDEX ON risk.incident_person (company_id, parent_id);
CREATE INDEX ON risk.risk (company_id, level);
CREATE INDEX ON risk.risk_control (company_id, control_id);
CREATE INDEX ON risk.rating (company_id, risk_id, rated_at);
CREATE INDEX ON risk.action (company_id, state, due_on);
CREATE INDEX ON risk.action (company_id, incident_id) WHERE incident_id IS NOT NULL;
CREATE INDEX ON risk.action (company_id, finding_id) WHERE finding_id IS NOT NULL;
CREATE INDEX ON risk.action (company_id, inspection_id) WHERE inspection_id IS NOT NULL;
CREATE INDEX ON risk.action (company_id, risk_id) WHERE risk_id IS NOT NULL;
CREATE INDEX ON risk.action (company_id, requirement_id) WHERE requirement_id IS NOT NULL;
CREATE INDEX ON risk.proof (company_id, record_type, record_id);
CREATE INDEX ON risk.requirement USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON risk.licence USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON risk.incident USING gin (title platform.gin_trgm_ops);
CREATE INDEX ON risk.action USING gin (title platform.gin_trgm_ops);
CREATE INDEX ON risk.risk USING gin (name platform.gin_trgm_ops);
