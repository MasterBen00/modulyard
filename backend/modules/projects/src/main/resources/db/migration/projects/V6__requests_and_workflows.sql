-- The own steps of a team. Every step still means one of the four states, so plans, reports and the client page go on working.
CREATE TABLE projects.workflow (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    in_order   boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('projects.workflow');
CALL platform.protect_company_table('projects.workflow');
CREATE TABLE projects.workflow_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    state      text    NOT NULL CHECK (state IN ('TODO', 'DOING', 'CHECKING', 'DONE')),
    role_id    uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.workflow (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id)
);
CALL platform.protect_company_table('projects.workflow_step');
ALTER TABLE projects.project ADD COLUMN workflow_id uuid, ADD FOREIGN KEY (company_id, workflow_id) REFERENCES projects.workflow (company_id, id);
-- The name of the step, as it is unique inside a workflow.
ALTER TABLE projects.task ADD COLUMN step text;

-- A form that makes a task.
CREATE TABLE projects.request_form (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    intro      text,
    thanks     text    NOT NULL,
    project_id uuid    NOT NULL,
    user_id    uuid REFERENCES platform.app_user,
    priority   text    NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    due_days   integer CHECK (due_days BETWEEN 0 AND 366),
    checklist  text,
    open       boolean NOT NULL DEFAULT false,
    code       text    NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CALL platform.make_record_table('projects.request_form');
CALL platform.protect_company_table('projects.request_form');
CREATE TABLE projects.request_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    kind       text    NOT NULL CHECK (kind IN ('TEXT', 'LONG', 'NUMBER', 'DATE', 'CHOICE', 'YES_NO')),
    choices    text,
    needed     boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.request_form (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('projects.request_question');
-- Who asked, so they hear when it is done.
CREATE TABLE projects.request (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    form_id    uuid        NOT NULL,
    task_id    uuid        NOT NULL,
    user_id    uuid REFERENCES platform.app_user,
    name       text        NOT NULL,
    email      text,
    told_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, task_id),
    FOREIGN KEY (company_id, form_id) REFERENCES projects.request_form (company_id, id),
    FOREIGN KEY (company_id, task_id) REFERENCES projects.task (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('projects.request');
