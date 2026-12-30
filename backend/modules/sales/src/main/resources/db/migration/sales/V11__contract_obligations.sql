CREATE TABLE sales.contract_obligation (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    contract_id uuid NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    due_on date NOT NULL,
    note text,
    proof text,
    completed_by_id uuid REFERENCES platform.app_user,
    completed_at timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contract_id) REFERENCES sales.contract (company_id, id),
    CHECK ((completed_at IS NULL) = (completed_by_id IS NULL)),
    CHECK (completed_at IS NULL OR coalesce(btrim(proof), '') <> '')
);
CALL platform.make_record_table('sales.contract_obligation');
CALL platform.protect_company_table('sales.contract_obligation');
CREATE INDEX ON sales.contract_obligation (company_id, contract_id, due_on);
