-- A provident fund. What goes in comes from two lines of the payslips, so it is not stored again here.
CREATE TABLE payroll.fund (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    own_code     text    NOT NULL,
    company_code text,
    account_id   uuid    NOT NULL,
    least_years  numeric NOT NULL DEFAULT 0 CHECK (least_years BETWEEN 0 AND 60),
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
-- Everything else that changes what a person has in it.
CREATE TABLE payroll.fund_move (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    fund_id      uuid    NOT NULL,
    employee_id  uuid    NOT NULL,
    kind         text    NOT NULL CHECK (kind IN ('BEFORE', 'PROFIT', 'PAID', 'KEPT')),
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'BOOKED')),
    date         date    NOT NULL,
    own          numeric NOT NULL DEFAULT 0 CHECK (own >= 0),
    company_part numeric NOT NULL DEFAULT 0 CHECK (company_part >= 0),
    bank_id      uuid,
    entry_id     uuid,
    note         text,
    UNIQUE (company_id, id),
    CHECK (own + company_part > 0),
    FOREIGN KEY (company_id, fund_id) REFERENCES payroll.fund (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.make_record_table('payroll.fund');
CALL platform.make_record_table('payroll.fund_move');
CALL platform.protect_company_table('payroll.fund');
CALL platform.protect_company_table('payroll.fund_move');
CREATE INDEX ON payroll.fund_move (company_id, fund_id, employee_id);
