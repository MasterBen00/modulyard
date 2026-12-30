ALTER TABLE rental.item ADD COLUMN recovery_group text;
ALTER TABLE rental.route ADD COLUMN transfer_cost numeric CHECK (transfer_cost >= 0);

CREATE TABLE rental.recovery_move (
    company_id uuid NOT NULL REFERENCES platform.company,
    block_id uuid PRIMARY KEY,
    contract_id uuid NOT NULL,
    unit_id uuid NOT NULL,
    from_branch_id uuid NOT NULL,
    to_branch_id uuid NOT NULL,
    FOREIGN KEY (company_id, block_id) REFERENCES rental.block (company_id, id),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id),
    FOREIGN KEY (company_id, from_branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, to_branch_id) REFERENCES platform.branch (company_id, id)
);
CALL platform.protect_company_table('rental.recovery_move');
CREATE INDEX ON rental.recovery_move (company_id, contract_id);
