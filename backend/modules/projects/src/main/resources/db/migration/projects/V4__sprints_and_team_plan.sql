-- A sprint is a short stretch of work with a goal. Points say how big a task is.
CREATE TABLE projects.sprint (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    project_id     uuid    NOT NULL,
    goal           text,
    starts_on      date    NOT NULL,
    ends_on        date    NOT NULL,
    state          text    NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'RUNNING', 'DONE')),
    -- Kept when it starts and when it ends, as tasks move on afterwards.
    planned_points integer CHECK (planned_points >= 0),
    done_points    integer CHECK (done_points >= 0),
    left_points    integer CHECK (left_points >= 0),
    CHECK (ends_on >= starts_on),
    CHECK ((state = 'PLANNED') = (planned_points IS NULL)),
    CHECK ((state = 'DONE') = (done_points IS NOT NULL) AND (state = 'DONE') = (left_points IS NOT NULL)),
    UNIQUE (company_id, id),
    UNIQUE (company_id, project_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CREATE UNIQUE INDEX one_running_sprint ON projects.sprint (company_id, project_id) WHERE state = 'RUNNING';
ALTER TABLE projects.task ADD COLUMN points integer CHECK (points BETWEEN 0 AND 1000), ADD COLUMN sprint_id uuid,
    ADD FOREIGN KEY (company_id, project_id, sprint_id) REFERENCES projects.sprint (company_id, project_id, id);
CREATE INDEX ON projects.task (company_id, sprint_id) WHERE sprint_id IS NOT NULL;
-- Hours a week of a person that are kept for a project.
CREATE TABLE projects.booking (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    user_id    uuid    NOT NULL REFERENCES platform.app_user,
    project_id uuid    NOT NULL,
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    hours      numeric NOT NULL CHECK (hours > 0 AND hours <= 168),
    note       text,
    CHECK (ends_on >= starts_on),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CREATE INDEX ON projects.booking (company_id, user_id, starts_on);
CALL platform.make_record_table('projects.sprint');
CALL platform.protect_company_table('projects.sprint');
CALL platform.make_record_table('projects.booking');
CALL platform.protect_company_table('projects.booking');
