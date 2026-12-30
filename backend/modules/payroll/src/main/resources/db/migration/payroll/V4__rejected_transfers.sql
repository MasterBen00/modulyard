CREATE TABLE payroll.rejected_transfer (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    run_id uuid NOT NULL,
    slip_id uuid NOT NULL,
    rejected_on date NOT NULL,
    rejection_reference text NOT NULL CHECK (length(trim(rejection_reference)) BETWEEN 1 AND 200),
    reason text NOT NULL CHECK (length(trim(reason)) BETWEEN 1 AND 1000),
    rejected_by uuid NOT NULL REFERENCES platform.app_user,
    return_entry_id uuid NOT NULL,
    retry_on date,
    retry_bank_id uuid,
    retry_reference text,
    retry_by uuid REFERENCES platform.app_user,
    retry_entry_id uuid,
    UNIQUE (company_id, slip_id, rejection_reference),
    UNIQUE (company_id, slip_id, retry_bank_id, retry_reference),
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id),
    FOREIGN KEY (company_id, slip_id) REFERENCES payroll.payslip (company_id, id),
    FOREIGN KEY (company_id, return_entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, retry_entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, retry_bank_id) REFERENCES accounting.account (company_id, id),
    CHECK (retry_on >= rejected_on),
    CHECK (num_nonnulls(retry_on, retry_bank_id, retry_reference, retry_by, retry_entry_id) IN (0, 5))
);
CALL platform.protect_company_table('payroll.rejected_transfer');
CREATE INDEX ON payroll.rejected_transfer (company_id, run_id);
CREATE UNIQUE INDEX one_unpaid_transfer ON payroll.rejected_transfer (company_id, slip_id) WHERE retry_on IS NULL;
