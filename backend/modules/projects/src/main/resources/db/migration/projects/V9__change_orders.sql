CREATE TABLE projects.change_order (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    project_id uuid NOT NULL,
    name text NOT NULL,
    scope text NOT NULL,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PROPOSED', 'APPROVED', 'REJECTED')),
    price_delta numeric,
    budget_delta numeric,
    hours_delta numeric,
    evidence text,
    base_version integer,
    decided_at timestamptz,
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('projects.change_order');
CALL platform.protect_company_table('projects.change_order');
CREATE INDEX ON projects.change_order (company_id, project_id);
