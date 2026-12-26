CALL platform.open_module_schema('hr');

-- How the company works.
CREATE TABLE hr.setting (
    company_id       uuid    PRIMARY KEY REFERENCES platform.company,
    leave_year_month integer NOT NULL DEFAULT 1 CHECK (leave_year_month BETWEEN 1 AND 12),
    away_limit       integer NOT NULL DEFAULT 2 CHECK (away_limit BETWEEN 1 AND 1000),
    own_ok           boolean NOT NULL DEFAULT false
);
CREATE TABLE hr.branch_time (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    branch_id  uuid NOT NULL,
    time_zone  text NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, branch_id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE hr.position (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.shift (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    starts         text    NOT NULL CHECK (starts ~ '^([01]\d|2[0-3]):[0-5]\d$'),
    ends           text    NOT NULL CHECK (ends ~ '^([01]\d|2[0-3]):[0-5]\d$'),
    break_minutes  integer NOT NULL DEFAULT 0 CHECK (break_minutes BETWEEN 0 AND 600),
    grace_minutes  integer NOT NULL DEFAULT 0 CHECK (grace_minutes BETWEEN 0 AND 240),
    overtime_after integer NOT NULL DEFAULT 0 CHECK (overtime_after BETWEEN 0 AND 600),
    count_early    boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.week (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE hr.week_day (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    weekday    text    NOT NULL CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    shift_id   uuid    NOT NULL,
    UNIQUE (company_id, parent_id, weekday),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.week (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES hr.shift (company_id, id)
);
CREATE TABLE hr.leave_type (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    paid          boolean NOT NULL DEFAULT true,
    counts        text    NOT NULL DEFAULT 'WORK_DAYS' CHECK (counts IN ('WORK_DAYS', 'ALL_DAYS')),
    half_days     boolean NOT NULL DEFAULT false,
    may_overdraw  boolean NOT NULL DEFAULT false,
    note          text,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.leave_rule (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    leave_type_id uuid    NOT NULL,
    starts_on     date    NOT NULL,
    ends_on       date    CHECK (ends_on >= starts_on),
    how           text    NOT NULL CHECK (how IN ('YEARLY', 'MONTHLY', 'WORKED')),
    days_a_year   numeric CHECK (days_a_year > 0 AND days_a_year <= 366),
    worked_days   integer CHECK (worked_days BETWEEN 1 AND 366),
    part_year     boolean NOT NULL DEFAULT false,
    after_months  integer NOT NULL DEFAULT 0 CHECK (after_months BETWEEN 0 AND 120),
    most          numeric CHECK (most > 0),
    carry_over    numeric CHECK (carry_over >= 0),
    carry_months  integer CHECK (carry_months BETWEEN 1 AND 11),
    note          text,
    UNIQUE (company_id, id),
    CHECK ((how = 'WORKED') = (worked_days IS NOT NULL)),
    CHECK ((how = 'WORKED') = (days_a_year IS NULL)),
    FOREIGN KEY (company_id, leave_type_id) REFERENCES hr.leave_type (company_id, id)
);
CREATE TABLE hr.claim_kind (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    limit_each     numeric CHECK (limit_each > 0),
    limit_month    numeric CHECK (limit_month > 0),
    receipt_above  numeric CHECK (receipt_above >= 0),
    note           text,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.checklist (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL CHECK (btrim(name) <> ''),
    kind          text NOT NULL CHECK (kind IN ('JOINING', 'LEAVING')),
    department_id uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CREATE TABLE hr.checklist_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    task       text    NOT NULL,
    who        text    NOT NULL CHECK (who IN ('HR', 'MANAGER', 'EMPLOYEE', 'PERSON')),
    person_id  uuid    REFERENCES platform.app_user,
    days       integer NOT NULL DEFAULT 0 CHECK (days BETWEEN -365 AND 365),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.checklist (company_id, id)
);

-- People. Salaries, bank, identity and personal details are never here; see private_detail and wage.
CREATE TABLE hr.employee (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL CHECK (btrim(name) <> ''),
    code          text NOT NULL,
    state         text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('JOINING', 'ACTIVE', 'LEFT')),
    user_id       uuid REFERENCES platform.app_user,
    contact_id    uuid,
    work_email    text,
    work_phone    text,
    joined_on     date NOT NULL,
    left_on       date CHECK (left_on >= joined_on),
    left_note     text,
    position_id   uuid,
    department_id uuid,
    branch_id     uuid,
    manager_id    uuid CHECK (manager_id <> id),
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, manager_id) REFERENCES hr.employee (company_id, id)
);
-- What somebody's job was from each day on. The newest one that has begun is the job today.
CREATE TABLE hr.job (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL,
    employee_id   uuid NOT NULL,
    kind          text NOT NULL CHECK (kind IN ('JOINED', 'TRANSFER', 'PROMOTION', 'CHANGE', 'CONFIRMED', 'LEFT', 'CAME_BACK')),
    starts_on     date NOT NULL,
    position_id   uuid,
    department_id uuid,
    branch_id     uuid,
    manager_id    uuid,
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, manager_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.contract (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid    NOT NULL REFERENCES platform.company,
    name              text    NOT NULL,
    employee_id       uuid    NOT NULL,
    kind              text    NOT NULL CHECK (kind IN ('PERMANENT', 'FIXED', 'PART_TIME', 'TRAINEE', 'CASUAL')),
    starts_on         date    NOT NULL,
    ends_on           date    CHECK (ends_on >= starts_on),
    probation_ends_on date    CHECK (probation_ends_on >= starts_on),
    confirmed_on      date,
    wage_kind         text    NOT NULL CHECK (wage_kind IN ('MONTHLY', 'WEEKLY', 'DAILY', 'HOURLY')),
    note              text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
-- Encrypted by the app, and bound to its row, so it cannot be read here or moved to another person.
CREATE TABLE hr.wage (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    contract_id uuid        NOT NULL,
    sealed      bytea       NOT NULL,
    changed_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, contract_id),
    FOREIGN KEY (company_id, contract_id) REFERENCES hr.contract (company_id, id)
);
CREATE TABLE hr.private_detail (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    employee_id uuid        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('PERSONAL', 'IDENTITY', 'BANK')),
    sealed      bytea       NOT NULL,
    changed_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, employee_id, kind),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.private_view (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    employee_id uuid        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('PERSONAL', 'IDENTITY', 'BANK', 'SALARY')),
    user_id     uuid        REFERENCES platform.app_user,
    reason      text        NOT NULL,
    at          timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.document (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    employee_id uuid    NOT NULL,
    kind        text    NOT NULL CHECK (kind IN ('CONTRACT', 'IDENTITY', 'PERMIT', 'CERTIFICATE', 'OTHER')),
    expires_on  date,
    remind_days integer NOT NULL DEFAULT 30 CHECK (remind_days BETWEEN 0 AND 365),
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.reminder (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    record_id  uuid NOT NULL,
    kind       text NOT NULL,
    due_on     date NOT NULL,
    UNIQUE (company_id, record_id, kind, due_on)
);
CREATE TABLE hr.step (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    employee_id  uuid    NOT NULL,
    kind         text    NOT NULL CHECK (kind IN ('JOINING', 'LEAVING')),
    assignee_id  uuid    REFERENCES platform.app_user,
    due_on       date    NOT NULL,
    done         boolean NOT NULL DEFAULT false,
    done_on      date,
    checklist_id uuid,
    UNIQUE (company_id, id),
    CHECK (done = (done_on IS NOT NULL)),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES hr.checklist (company_id, id)
);

-- Working time.
CREATE TABLE hr.week_rule (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL,
    week_id       uuid NOT NULL,
    starts_on     date NOT NULL,
    ends_on       date CHECK (ends_on >= starts_on),
    employee_id   uuid,
    department_id uuid,
    branch_id     uuid,
    UNIQUE (company_id, id),
    CHECK (num_nonnulls(employee_id, department_id, branch_id) <= 1),
    FOREIGN KEY (company_id, week_id) REFERENCES hr.week (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE hr.holiday (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    date       date NOT NULL,
    branch_id  uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE hr.roster (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    employee_id uuid NOT NULL,
    day         date NOT NULL,
    shift_id    uuid,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES hr.shift (company_id, id)
);
CREATE TABLE hr.attendance (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    name        text        NOT NULL,
    employee_id uuid        NOT NULL,
    -- The working day it belongs to. A night shift belongs to the day it starts.
    day         date        NOT NULL,
    from_time   text,
    to_time     text,
    started_at  timestamptz,
    ended_at    timestamptz,
    source      text        NOT NULL CHECK (source IN ('WEB', 'DEVICE', 'HAND', 'CORRECTION')),
    note        text,
    UNIQUE (company_id, id),
    CHECK (ended_at > started_at),
    CHECK (started_at IS NOT NULL OR ended_at IS NOT NULL),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
-- Every press of a button and swipe of a card, as it arrived.
CREATE TABLE hr.punch (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    employee_id   uuid        NOT NULL,
    at            timestamptz NOT NULL,
    direction     text        CHECK (direction IN ('IN', 'OUT')),
    source        text        NOT NULL CHECK (source IN ('WEB', 'DEVICE')),
    device        text,
    key           text        NOT NULL,
    attendance_id uuid,
    received_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, key),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, attendance_id) REFERENCES hr.attendance (company_id, id)
);
CREATE TABLE hr.correction (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    employee_id   uuid    NOT NULL,
    attendance_id uuid,
    day           date    NOT NULL,
    from_time     text,
    to_time       text,
    remove        boolean NOT NULL DEFAULT false,
    reason        text    NOT NULL,
    state         text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'APPROVED', 'REFUSED', 'CANCELLED')),
    manager_ok    boolean NOT NULL DEFAULT false,
    rules_ok      boolean NOT NULL DEFAULT false,
    decided_by_id uuid    REFERENCES platform.app_user,
    decision_note text,
    UNIQUE (company_id, id),
    CHECK (NOT remove OR attendance_id IS NOT NULL),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, attendance_id) REFERENCES hr.attendance (company_id, id)
);

-- Leave.
CREATE TABLE hr.leave_request (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    employee_id   uuid    NOT NULL,
    leave_type_id uuid    NOT NULL,
    starts_on     date    NOT NULL,
    ends_on       date    NOT NULL,
    starts_midday boolean NOT NULL DEFAULT false,
    ends_midday   boolean NOT NULL DEFAULT false,
    days          numeric NOT NULL CHECK (days >= 0),
    note          text,
    state         text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'APPROVED', 'REFUSED', 'CANCELLED')),
    manager_ok    boolean NOT NULL DEFAULT false,
    rules_ok      boolean NOT NULL DEFAULT false,
    decided_by_id uuid    REFERENCES platform.app_user,
    decision_note text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, leave_type_id) REFERENCES hr.leave_type (company_id, id)
);
CREATE TABLE hr.leave_day (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    request_id uuid    NOT NULL,
    day        date    NOT NULL,
    part       text    NOT NULL CHECK (part IN ('FULL', 'FIRST', 'SECOND')),
    UNIQUE (company_id, request_id, day),
    FOREIGN KEY (company_id, request_id) REFERENCES hr.leave_request (company_id, id)
);
-- Balance = earned - used - expired. Lines are only added; a mistake gets a line with the opposite sign.
CREATE TABLE hr.leave_entry (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    employee_id   uuid    NOT NULL,
    leave_type_id uuid    NOT NULL,
    date          date    NOT NULL,
    kind          text    NOT NULL CHECK (kind IN ('EARNED', 'USED', 'EXPIRED')),
    days          numeric NOT NULL,
    -- What the rule gave before its upper limit cut it off.
    counted       numeric,
    key           text,
    request_id    uuid,
    rule_id       uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, employee_id, leave_type_id, key),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, leave_type_id) REFERENCES hr.leave_type (company_id, id),
    FOREIGN KEY (company_id, request_id) REFERENCES hr.leave_request (company_id, id),
    FOREIGN KEY (company_id, rule_id) REFERENCES hr.leave_rule (company_id, id)
);

-- Expenses.
CREATE TABLE hr.claim (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    number         text    NOT NULL DEFAULT 'Draft',
    employee_id    uuid    NOT NULL,
    currency       text    NOT NULL,
    total          numeric NOT NULL DEFAULT 0,
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'APPROVED', 'REFUSED', 'CANCELLED', 'REPAID')),
    manager_ok     boolean NOT NULL DEFAULT false,
    rules_ok       boolean NOT NULL DEFAULT false,
    decided_by_id  uuid    REFERENCES platform.app_user,
    decision_note  text,
    approved_on    date,
    paid_on        date,
    paid_how       text    CHECK (paid_how IN ('BANK', 'CASH', 'WALLET', 'PAYROLL')),
    paid_reference text,
    UNIQUE (company_id, id),
    CHECK ((state = 'REPAID') = (paid_on IS NOT NULL)),
    CHECK ((paid_on IS NULL) = (paid_how IS NULL)),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE hr.claim_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    date        date    NOT NULL,
    kind_id     uuid    NOT NULL,
    description text    NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.claim (company_id, id),
    FOREIGN KEY (company_id, kind_id) REFERENCES hr.claim_kind (company_id, id)
);
-- Kept here, so an employee can add and see the receipts of a claim without access to the list of claims.
CREATE TABLE hr.receipt (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    claim_id     uuid        NOT NULL,
    name         text        NOT NULL,
    content_type text        NOT NULL,
    content      bytea       NOT NULL CHECK (length(content) <= 5000000),
    added_at     timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, claim_id) REFERENCES hr.claim (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['branch_time', 'position', 'shift', 'week', 'leave_type', 'leave_rule', 'claim_kind', 'checklist', 'employee', 'job', 'contract', 'document', 'step',
                                'week_rule', 'holiday', 'roster', 'attendance', 'correction', 'leave_request', 'leave_entry', 'claim'] LOOP
        CALL platform.make_record_table(('hr.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'hr' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('hr.' || name)::regclass);
    END LOOP;
END $$;
-- Nobody can rewrite the leave ledger, or hide that they looked at a salary.
REVOKE UPDATE, DELETE ON hr.leave_entry, hr.private_view, hr.punch FROM modulyard_app;
-- Reading a line with a lock needs the right to change something. Its version says nothing about leave.
GRANT UPDATE (version) ON hr.leave_entry TO modulyard_app;

CREATE UNIQUE INDEX employee_code ON hr.employee (company_id, lower(code));
CREATE UNIQUE INDEX employee_user ON hr.employee (company_id, user_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX roster_day ON hr.roster (company_id, employee_id, day) WHERE archived_at IS NULL;
CREATE INDEX ON hr.employee USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON hr.employee USING gin (code platform.gin_trgm_ops);
CREATE INDEX ON hr.employee (company_id, manager_id);
CREATE INDEX ON hr.employee (company_id, department_id);
CREATE INDEX ON hr.job (company_id, employee_id, starts_on);
CREATE INDEX ON hr.contract (company_id, employee_id, starts_on);
CREATE INDEX ON hr.private_view (company_id, employee_id, id DESC);
CREATE INDEX ON hr.document (company_id, employee_id);
CREATE INDEX ON hr.document (company_id, expires_on);
CREATE INDEX ON hr.step (company_id, employee_id);
CREATE INDEX ON hr.step (company_id, assignee_id) WHERE NOT done;
CREATE INDEX ON hr.week_rule (company_id, starts_on);
CREATE INDEX ON hr.holiday (company_id, date);
CREATE INDEX ON hr.attendance (company_id, employee_id, day);
CREATE INDEX ON hr.attendance (company_id, day);
CREATE INDEX ON hr.punch (company_id, employee_id, at);
CREATE INDEX ON hr.correction (company_id, employee_id, day);
CREATE INDEX ON hr.leave_request (company_id, employee_id, starts_on);
CREATE INDEX ON hr.leave_request (company_id, starts_on, ends_on) WHERE state IN ('WAITING', 'APPROVED');
CREATE INDEX ON hr.leave_day (company_id, day);
CREATE INDEX ON hr.leave_entry (company_id, employee_id, leave_type_id, date);
CREATE INDEX ON hr.leave_entry (company_id, date);
CREATE INDEX ON hr.claim (company_id, employee_id);
CREATE INDEX ON hr.claim (company_id, state);
CREATE INDEX ON hr.claim_line (company_id, parent_id);
CREATE INDEX ON hr.receipt (company_id, claim_id);
