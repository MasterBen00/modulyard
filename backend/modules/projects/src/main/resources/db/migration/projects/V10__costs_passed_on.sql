-- Costs of a project that the client pays, each of them once.
ALTER TABLE projects.project ADD COLUMN cost_markup numeric CHECK (cost_markup BETWEEN 0 AND 1000);
ALTER TABLE projects.charge ADD COLUMN entry_line_id uuid, ADD CHECK (entry_line_id IS NULL OR time_id IS NULL AND task_id IS NULL);
CREATE UNIQUE INDEX cost_billed_once ON projects.charge (company_id, entry_line_id) WHERE active;
