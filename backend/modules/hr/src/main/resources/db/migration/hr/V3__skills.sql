-- What people can do, until when their proof holds, and what a position needs.
CREATE TABLE hr.skill (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    months     integer CHECK (months BETWEEN 1 AND 600), -- how long proof of it holds; empty: for good
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE hr.skill_held (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL,
    employee_id uuid    NOT NULL,
    skill_id    uuid    NOT NULL,
    level       integer NOT NULL CHECK (level BETWEEN 1 AND 5),
    checked_on  date    NOT NULL,
    expires_on  date,
    remind_days integer NOT NULL DEFAULT 30 CHECK (remind_days BETWEEN 0 AND 365),
    proof       text,
    note        text,
    UNIQUE (company_id, id),
    CHECK (expires_on >= checked_on),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, skill_id) REFERENCES hr.skill (company_id, id)
);
CREATE TABLE hr.position_skill (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    skill_id   uuid    NOT NULL,
    level      integer NOT NULL CHECK (level BETWEEN 1 AND 5),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.position (company_id, id),
    FOREIGN KEY (company_id, skill_id) REFERENCES hr.skill (company_id, id)
);
CREATE INDEX ON hr.position_skill (company_id, parent_id);
CALL platform.make_record_table('hr.skill');
CALL platform.make_record_table('hr.skill_held');
CALL platform.protect_company_table('hr.skill');
CALL platform.protect_company_table('hr.skill_held');
CALL platform.protect_company_table('hr.position_skill');
CREATE UNIQUE INDEX one_level_of_a_skill ON hr.skill_held (company_id, employee_id, skill_id) WHERE archived_at IS NULL;
