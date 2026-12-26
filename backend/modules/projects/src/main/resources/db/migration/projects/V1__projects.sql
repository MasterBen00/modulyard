CALL platform.open_module_schema('projects');

CREATE TABLE projects.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    rate       numeric CHECK (rate >= 0),
    cost_rate  numeric CHECK (cost_rate >= 0),
    week_hours  numeric NOT NULL DEFAULT 40 CHECK (week_hours > 0 AND week_hours <= 168),
    approve_own boolean NOT NULL DEFAULT false
);
CREATE TABLE projects.project_role (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE projects.template (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    billing      text NOT NULL CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'NONE')),
    budget_hours numeric CHECK (budget_hours >= 0),
    description  text,
    UNIQUE (company_id, id)
);
CREATE TABLE projects.template_task (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    parent_id     uuid    NOT NULL,
    position      integer NOT NULL,
    name          text    NOT NULL,
    start_day     integer NOT NULL CHECK (start_day >= 0),
    days          integer NOT NULL CHECK (days > 0),
    planned_hours numeric CHECK (planned_hours >= 0),
    milestone     boolean NOT NULL DEFAULT false,
    waits_for     integer,
    part_of       integer,
    CHECK (waits_for BETWEEN 1 AND position AND part_of BETWEEN 1 AND position),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.template (company_id, id)
);
CREATE TABLE projects.project (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    contact_id     uuid,
    manager_id     uuid    NOT NULL REFERENCES platform.app_user,
    state          text    NOT NULL CHECK (state IN ('PLANNED', 'ACTIVE', 'PAUSED', 'DONE', 'CANCELLED')),
    starts_on      date    NOT NULL,
    ends_on        date    CHECK (ends_on >= starts_on),
    billing        text    NOT NULL CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'NONE')),
    price          numeric CHECK (price >= 0),
    item_id        uuid,
    budget         numeric CHECK (budget >= 0),
    budget_hours   numeric CHECK (budget_hours >= 0),
    -- Bills and cash entries carry this label, which is how their cost reaches the project.
    cost_centre_id uuid    NOT NULL,
    template_id    uuid,
    description    text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    UNIQUE (company_id, cost_centre_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id),
    FOREIGN KEY (company_id, template_id) REFERENCES projects.template (company_id, id)
);
CREATE TABLE projects.project_member (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    user_id    uuid    NOT NULL REFERENCES platform.app_user,
    role_id    uuid,
    UNIQUE (company_id, parent_id, user_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, role_id) REFERENCES projects.project_role (company_id, id)
);
CREATE TABLE projects.task (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    project_id    uuid    NOT NULL,
    part_of_id    uuid    CHECK (part_of_id <> id),
    state         text    NOT NULL CHECK (state IN ('TODO', 'DOING', 'CHECKING', 'DONE')),
    priority      text    NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    labels        text[],
    starts_on     date,
    due_on        date    CHECK (due_on >= starts_on),
    planned_hours numeric CHECK (planned_hours >= 0),
    not_billable  boolean NOT NULL DEFAULT false,
    milestone     boolean NOT NULL DEFAULT false,
    amount        numeric CHECK (amount > 0),
    repeats       text    CHECK (repeats IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    every         integer CHECK (every BETWEEN 1 AND 366),
    repeat_until  date,
    next_id       uuid,
    done_on       date,
    description   text,
    CHECK (amount IS NULL OR milestone),
    CHECK (repeats IS NULL OR due_on IS NOT NULL),
    UNIQUE (company_id, id),
    UNIQUE (company_id, project_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, project_id, part_of_id) REFERENCES projects.task (company_id, project_id, id),
    FOREIGN KEY (company_id, next_id) REFERENCES projects.task (company_id, id)
);
CREATE TABLE projects.task_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    user_id    uuid    NOT NULL REFERENCES platform.app_user,
    UNIQUE (company_id, parent_id, user_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.task (company_id, id)
);
CREATE TABLE projects.task_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.task (company_id, id)
);
-- The task parent_id cannot be finished before task_id is.
CREATE TABLE projects.task_wait (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    task_id    uuid    NOT NULL CHECK (task_id <> parent_id),
    UNIQUE (company_id, parent_id, task_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.task (company_id, id),
    FOREIGN KEY (company_id, task_id) REFERENCES projects.task (company_id, id)
);
CREATE TABLE projects.rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    user_id    uuid    REFERENCES platform.app_user,
    role_id    uuid,
    project_id uuid,
    task_id    uuid,
    rate       numeric CHECK (rate >= 0),
    cost_rate  numeric CHECK (cost_rate >= 0),
    starts_on  date,
    ends_on    date    CHECK (ends_on >= starts_on),
    CHECK (num_nonnulls(user_id, role_id, project_id, task_id) > 0),
    CHECK (num_nonnulls(rate, cost_rate) > 0),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, role_id) REFERENCES projects.project_role (company_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, task_id) REFERENCES projects.task (company_id, id)
);
CREATE TABLE projects.time_entry (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    user_id      uuid    NOT NULL REFERENCES platform.app_user,
    date         date    NOT NULL,
    project_id   uuid    NOT NULL,
    task_id      uuid,
    hours        numeric NOT NULL CHECK (hours BETWEEN 0 AND 24),
    not_billable boolean NOT NULL DEFAULT false,
    note         text,
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'APPROVED', 'CORRECTED')),
    -- Kept from the moment of approval, so later rate changes do not reach back.
    rate         numeric CHECK (rate >= 0),
    rate_from    text,
    cost_rate    numeric CHECK (cost_rate >= 0),
    cost_from    text,
    approver_id  uuid    REFERENCES platform.app_user,
    approved_on  date,
    corrects_id  uuid,
    CHECK (hours > 0 OR corrects_id IS NOT NULL),
    CHECK (state NOT IN ('APPROVED', 'CORRECTED') OR approved_on IS NOT NULL),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, project_id, task_id) REFERENCES projects.task (company_id, project_id, id),
    FOREIGN KEY (company_id, corrects_id) REFERENCES projects.time_entry (company_id, id)
);
CREATE UNIQUE INDEX one_correction ON projects.time_entry (company_id, corrects_id) WHERE state IN ('APPROVED', 'CORRECTED');
CREATE TABLE projects.timer (
    company_id uuid        NOT NULL REFERENCES platform.company,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    project_id uuid        NOT NULL,
    task_id    uuid,
    note       text,
    started_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, user_id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, project_id, task_id) REFERENCES projects.task (company_id, project_id, id)
);
-- What each invoice line is for. part_id is one line; several hours can share it.
CREATE TABLE projects.charge (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    project_id      uuid    NOT NULL,
    part_id         uuid    NOT NULL,
    time_id         uuid,
    task_id         uuid,
    invoice_id      uuid    NOT NULL,
    invoice_line_id uuid    NOT NULL,
    active          boolean NOT NULL DEFAULT true,
    CHECK (time_id IS NULL OR task_id IS NULL),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, time_id) REFERENCES projects.time_entry (company_id, id),
    FOREIGN KEY (company_id, task_id) REFERENCES projects.task (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
-- The last guard against billing an hour or a milestone twice.
CREATE UNIQUE INDEX hour_billed_once ON projects.charge (company_id, time_id) WHERE active;
CREATE UNIQUE INDEX milestone_billed_once ON projects.charge (company_id, task_id) WHERE active;
CREATE INDEX ON projects.charge (company_id, project_id);
CREATE INDEX ON projects.charge (company_id, invoice_id);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['project_role', 'template', 'project', 'task', 'rate', 'time_entry'] LOOP
        CALL platform.make_record_table(('projects.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['template_task', 'task_check'] LOOP
        EXECUTE format('CREATE INDEX ON projects.%I (company_id, parent_id)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['project_role', 'template', 'project', 'task', 'rate'] LOOP
        EXECUTE format('CREATE INDEX ON projects.%I USING gin (name platform.gin_trgm_ops)', name);
        EXECUTE format('CREATE INDEX ON projects.%I (company_id, name)', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'projects' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('projects.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON projects.project (company_id, contact_id);
CREATE INDEX ON projects.project_member (company_id, user_id);
CREATE INDEX ON projects.task (company_id, project_id);
CREATE INDEX ON projects.task (company_id, part_of_id);
CREATE INDEX ON projects.task (company_id, due_on) WHERE state <> 'DONE';
CREATE INDEX ON projects.task_person (company_id, user_id);
CREATE INDEX ON projects.task_wait (company_id, task_id);
CREATE INDEX ON projects.time_entry (company_id, date DESC, id DESC);
CREATE INDEX ON projects.time_entry USING gin (note platform.gin_trgm_ops);
CREATE INDEX ON projects.project USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON projects.time_entry (company_id, project_id);
CREATE INDEX ON projects.time_entry (company_id, task_id);
CREATE INDEX ON projects.time_entry (company_id, owner_id, date);
CREATE INDEX ON projects.time_entry (company_id, corrects_id);
CREATE INDEX ON projects.time_entry (company_id, date) WHERE state = 'SENT';
