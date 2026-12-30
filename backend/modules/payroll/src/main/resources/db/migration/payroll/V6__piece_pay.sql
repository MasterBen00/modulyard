-- Pay by the piece gets on the payslip by itself, for pieces made from this day on. Empty means that somebody enters it by hand.
ALTER TABLE payroll.setting ADD COLUMN pieces_from date;
-- An extra that the pay run made from the pieces. There is at most one that no run has used yet.
ALTER TABLE payroll.input ADD COLUMN pieces boolean NOT NULL DEFAULT false;
CREATE UNIQUE INDEX input_open_pieces ON payroll.input (company_id, employee_id) WHERE pieces AND run_id IS NULL AND archived_at IS NULL;
