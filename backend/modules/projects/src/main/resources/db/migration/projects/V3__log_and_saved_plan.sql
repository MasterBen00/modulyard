-- The end each task had when the plan was saved, to see later how far it moved.
ALTER TABLE projects.task ADD COLUMN saved_due_on date;
ALTER TABLE projects.project ADD COLUMN plan_saved_on date;
CREATE TABLE projects.log (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    project_id  uuid    NOT NULL,
    kind        text    NOT NULL CHECK (kind IN ('RISK', 'ISSUE', 'DECISION', 'CHANGE')),
    state       text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'ACCEPTED', 'REFUSED')),
    likelihood  text    CHECK (likelihood IN ('LOW', 'MEDIUM', 'HIGH')),
    impact      text    CHECK (impact IN ('LOW', 'MEDIUM', 'HIGH')),
    weight      integer CHECK (weight BETWEEN 1 AND 9),
    person_id   uuid    REFERENCES platform.app_user,
    due_on      date,
    about       text,
    answer      text,
    -- Only for a change: what it adds, or takes off when below zero.
    price       numeric,
    hours       numeric,
    new_end     date,
    closed_on   date,
    UNIQUE (company_id, id),
    CHECK (kind = 'CHANGE' OR (state IN ('OPEN', 'DONE') AND num_nonnulls(price, hours, new_end) = 0)),
    CHECK (kind <> 'CHANGE' OR state <> 'DONE'),
    CHECK ((state = 'OPEN') = (closed_on IS NULL)),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CREATE INDEX ON projects.log (company_id, project_id);
CALL platform.make_record_table('projects.log');
CALL platform.protect_company_table('projects.log');
