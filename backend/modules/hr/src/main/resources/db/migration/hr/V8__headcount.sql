CREATE TABLE hr.headcount_plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    position_id uuid NOT NULL,
    department_id uuid NOT NULL,
    seats integer NOT NULL CHECK (seats BETWEEN 0 AND 100000),
    UNIQUE (company_id, id),
    UNIQUE (company_id, position_id, department_id),
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CALL platform.make_record_table('hr.headcount_plan');
CALL platform.protect_company_table('hr.headcount_plan');

ALTER TABLE hr.opening ADD COLUMN approved_by_id uuid REFERENCES platform.app_user,
    ADD COLUMN approved_at timestamptz,
    ADD CHECK ((approved_at IS NULL) = (approved_by_id IS NULL));
CREATE INDEX ON hr.opening (company_id, position_id, department_id) WHERE archived_at IS NULL;
CREATE INDEX ON hr.employee (company_id, position_id, department_id) WHERE archived_at IS NULL AND state <> 'LEFT';
