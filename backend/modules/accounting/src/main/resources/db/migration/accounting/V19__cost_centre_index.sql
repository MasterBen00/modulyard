-- The result of a cost centre, a fund or a project is added up from these lines.
CREATE INDEX entry_line_company_id_cost_centre_id_idx ON accounting.entry_line (company_id, cost_centre_id) WHERE cost_centre_id IS NOT NULL;
