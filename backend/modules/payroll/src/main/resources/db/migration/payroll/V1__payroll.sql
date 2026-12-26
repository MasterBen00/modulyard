CALL platform.open_module_schema('payroll');

-- How the company pays.
CREATE TABLE payroll.setting (
    company_id       uuid    PRIMARY KEY REFERENCES platform.company,
    unusual_percent  numeric NOT NULL DEFAULT 20 CHECK (unusual_percent > 0),
    attendance_from  date,
    daily_pays       text    NOT NULL DEFAULT 'MONTH' CHECK (daily_pays IN ('MONTH', 'WEEK')),
    hourly_pays      text    NOT NULL DEFAULT 'MONTH' CHECK (hourly_pays IN ('MONTH', 'WEEK')),
    loan_percent     numeric NOT NULL DEFAULT 50 CHECK (loan_percent BETWEEN 0 AND 100),
    loan_leaves      numeric NOT NULL DEFAULT 0 CHECK (loan_leaves >= 0),
    look_back        integer NOT NULL DEFAULT 3 CHECK (look_back BETWEEN 0 AND 12),
    with_claims      boolean NOT NULL DEFAULT true,
    pay_days         integer NOT NULL DEFAULT 7 CHECK (pay_days BETWEEN 0 AND 60),
    smallest_group   integer NOT NULL DEFAULT 2 CHECK (smallest_group BETWEEN 1 AND 50),
    wage_account_id  uuid,
    FOREIGN KEY (company_id, wage_account_id) REFERENCES accounting.account (company_id, id)
);

-- ---- runs and payslips
CREATE TABLE payroll.run (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    name             text    NOT NULL,
    pays             text    NOT NULL CHECK (pays IN ('MONTH', 'WEEK')),
    starts_on        date    NOT NULL,
    ends_on          date    NOT NULL,
    pay_on           date,
    book_on          date    NOT NULL,
    festival_percent numeric CHECK (festival_percent BETWEEN 0 AND 1000),
    note             text,
    state            text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'APPROVED', 'PAID')),
    people           integer,
    earnings         numeric,
    paid_back        numeric,
    deductions       numeric,
    net              numeric CHECK (net >= 0 OR state = 'DRAFT'),
    employer         numeric,
    cost             numeric,
    tax              numeric,
    overtime         numeric,
    worked_at        timestamptz,
    worked_by_id     uuid REFERENCES platform.app_user,
    sent_by_id       uuid REFERENCES platform.app_user,
    asked            boolean NOT NULL DEFAULT false,
    approved_by_id   uuid REFERENCES platform.app_user,
    approved_at      timestamptz,
    entry_id         uuid,
    paid_on          date,
    bank_account_id  uuid,
    pay_reference    text,
    pay_entry_id     uuid,
    -- As the setting was when this run was worked out, so later corrections count the same days.
    attendance_from  date,
    CHECK (starts_on <= ends_on),
    CHECK (state IN ('DRAFT', 'WAITING') OR approved_at IS NOT NULL),
    CHECK (state <> 'PAID' OR paid_on IS NOT NULL),
    -- Net pay equals earnings, with expenses paid back, minus deductions.
    CHECK (net = earnings + paid_back - deductions),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, bank_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, pay_entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE UNIQUE INDEX run_once ON payroll.run (company_id, pays, starts_on) WHERE state <> 'DRAFT';
-- Everything a payslip used and every amount on it is in "sealed", which only the app can open.
CREATE TABLE payroll.payslip (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    number        text NOT NULL DEFAULT 'Draft',
    name          text NOT NULL,
    run_id        uuid NOT NULL,
    employee_id   uuid NOT NULL,
    department_id uuid,
    starts_on     date NOT NULL,
    ends_on       date NOT NULL,
    state         text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'APPROVED', 'PAID')),
    sealed        bytea NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, run_id, employee_id),
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CREATE UNIQUE INDEX payslip_number ON payroll.payslip (company_id, number) WHERE number <> 'Draft';
CREATE TABLE payroll.notice (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    run_id      uuid NOT NULL,
    employee_id uuid,
    level       text NOT NULL CHECK (level IN ('STOP', 'LOOK')),
    code        text NOT NULL,
    text        text NOT NULL,
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
CREATE TABLE payroll.run_skip (
    company_id  uuid NOT NULL REFERENCES platform.company,
    run_id      uuid NOT NULL,
    employee_id uuid NOT NULL,
    reason      text NOT NULL CHECK (btrim(reason) <> ''),
    -- Whether a later run makes up for it. Otherwise this person was paid another way.
    later       boolean NOT NULL,
    PRIMARY KEY (company_id, run_id, employee_id),
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);
-- Who looked at whose pay. Nobody can change it.
CREATE TABLE payroll.look (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    employee_id uuid        NOT NULL,
    user_id     uuid        REFERENCES platform.app_user,
    reason      text        NOT NULL,
    at          timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id)
);

-- ---- structures
CREATE TABLE payroll.structure (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    used_in_id uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, used_in_id) REFERENCES payroll.run (company_id, id)
);
CREATE TABLE payroll.structure_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    code       text    NOT NULL,
    title      text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('EARNING', 'DEDUCTION', 'EMPLOYER', 'STEP')),
    how        text    NOT NULL CHECK (how IN ('FIXED', 'PERCENT', 'FORMULA')),
    amount     numeric,
    base       text,
    formula    text,
    whole      boolean NOT NULL DEFAULT false,
    taxable    boolean NOT NULL DEFAULT false,
    account_id uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES payroll.structure (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE payroll.structure_use (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL,
    structure_id  uuid NOT NULL,
    starts_on     date NOT NULL,
    ends_on       date,
    employee_id   uuid,
    department_id uuid,
    branch_id     uuid,
    CHECK (ends_on >= starts_on),
    CHECK (num_nonnulls(employee_id, department_id, branch_id) <= 1),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, structure_id) REFERENCES payroll.structure (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE payroll.rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    code       text    NOT NULL,
    starts_on  date    NOT NULL,
    value      numeric NOT NULL,
    source     text,
    UNIQUE (company_id, id)
);

-- ---- what is added or taken off for one person
CREATE TABLE payroll.input_kind (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    what       text    NOT NULL CHECK (what IN ('EARNING', 'DEDUCTION', 'QUANTITY')),
    code       text,
    taxable    boolean NOT NULL DEFAULT false,
    account_id uuid,
    note       text,
    CHECK ((what = 'QUANTITY') = (code IS NOT NULL)),
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE payroll.input (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL,
    employee_id uuid    NOT NULL,
    kind_id     uuid    NOT NULL,
    date        date    NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    note        text,
    run_id      uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, kind_id) REFERENCES payroll.input_kind (company_id, id),
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id)
);
CREATE TABLE payroll.loan (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    employee_id uuid    NOT NULL,
    kind        text    NOT NULL CHECK (kind IN ('LOAN', 'ADVANCE')),
    amount      numeric NOT NULL CHECK (amount > 0),
    instalment  numeric NOT NULL CHECK (instalment > 0),
    starts_on   date    NOT NULL,
    balance     numeric NOT NULL,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'CLOSED')),
    paid_out_on date,
    entry_id    uuid,
    note        text,
    CHECK (balance BETWEEN 0 AND amount),
    CHECK ((state = 'CLOSED') = (balance = 0)),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE payroll.loan_entry (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    loan_id    uuid    NOT NULL,
    run_id     uuid,
    entry_id   uuid,
    date       date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    balance    numeric NOT NULL CHECK (balance >= 0),
    UNIQUE (company_id, loan_id, run_id),
    FOREIGN KEY (company_id, loan_id) REFERENCES payroll.loan (company_id, id),
    FOREIGN KEY (company_id, run_id) REFERENCES payroll.run (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);

-- ---- income tax
CREATE TABLE payroll.tax_group (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE payroll.tax_rule (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    starts_on      date    NOT NULL,
    ends_on        date,
    year_month     integer NOT NULL CHECK (year_month BETWEEN 1 AND 12),
    exempt_divisor numeric CHECK (exempt_divisor >= 1),
    exempt_most    numeric CHECK (exempt_most >= 0),
    extra_free     numeric CHECK (extra_free >= 0),
    minimum        numeric CHECK (minimum >= 0),
    minimum_new    numeric CHECK (minimum_new >= 0),
    rebate_income  numeric CHECK (rebate_income BETWEEN 0 AND 100),
    rebate_invested numeric CHECK (rebate_invested BETWEEN 0 AND 100),
    rebate_most    numeric CHECK (rebate_most >= 0),
    source         text,
    CHECK (ends_on >= starts_on),
    UNIQUE (company_id, id)
);
CREATE TABLE payroll.tax_band (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    width      numeric CHECK (width > 0),
    percent    numeric NOT NULL CHECK (percent BETWEEN 0 AND 100),
    FOREIGN KEY (company_id, parent_id) REFERENCES payroll.tax_rule (company_id, id)
);
CREATE TABLE payroll.tax_free (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    group_id   uuid    NOT NULL,
    amount     numeric NOT NULL CHECK (amount >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES payroll.tax_rule (company_id, id),
    FOREIGN KEY (company_id, group_id) REFERENCES payroll.tax_group (company_id, id)
);
CREATE TABLE payroll.tax_profile (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL,
    employee_id     uuid    NOT NULL,
    starts_on       date    NOT NULL,
    group_id        uuid,
    extra           boolean NOT NULL DEFAULT false,
    new_taxpayer    boolean NOT NULL DEFAULT false,
    exempt          boolean NOT NULL DEFAULT false,
    invested        numeric CHECK (invested >= 0),
    earned_before   numeric CHECK (earned_before >= 0),
    withheld_before numeric CHECK (withheld_before >= 0),
    note            text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, employee_id) REFERENCES hr.employee (company_id, id),
    FOREIGN KEY (company_id, group_id) REFERENCES payroll.tax_group (company_id, id)
);

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['run', 'payslip', 'structure', 'structure_use', 'rate', 'input_kind', 'input', 'loan', 'tax_group', 'tax_rule', 'tax_profile'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'payroll.' || t);
    END LOOP;
    FOREACH t IN ARRAY ARRAY['setting', 'run', 'payslip', 'notice', 'run_skip', 'look', 'structure', 'structure_line', 'structure_use', 'rate', 'input_kind', 'input', 'loan', 'loan_entry', 'tax_group', 'tax_rule', 'tax_band', 'tax_free', 'tax_profile'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'payroll.' || t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX rate_day ON payroll.rate (company_id, code, starts_on) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX profile_day ON payroll.tax_profile (company_id, employee_id, starts_on) WHERE archived_at IS NULL;

-- ---- an approved run never changes, whatever the program does
CREATE FUNCTION payroll.guard_run() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE may text[] := ARRAY['version', 'updated_at'];
BEGIN
    IF OLD.state IN ('DRAFT', 'WAITING') THEN
        IF TG_OP = 'UPDATE' AND (NEW.state = 'PAID' OR OLD.state = 'DRAFT' AND NEW.state = 'APPROVED') THEN RAISE EXCEPTION 'A pay run is sent, approved and then paid'; END IF;
        RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
    END IF;
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'An approved pay run never changes'; END IF;
    IF OLD.state = 'APPROVED' AND NEW.state = 'PAID' THEN may := may || ARRAY['state', 'paid_on', 'bank_account_id', 'pay_reference', 'pay_entry_id']; END IF;
    IF to_jsonb(OLD) - may <> to_jsonb(NEW) - may THEN RAISE EXCEPTION 'An approved pay run never changes'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER guard BEFORE UPDATE OR DELETE ON payroll.run FOR EACH ROW EXECUTE FUNCTION payroll.guard_run();

CREATE FUNCTION payroll.guard_part() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    may    text[] := ARRAY['version', 'updated_at'];
    before uuid := CASE WHEN TG_OP <> 'INSERT' THEN OLD.run_id END;
    after  uuid := CASE WHEN TG_OP <> 'DELETE' THEN NEW.run_id END;
BEGIN
    IF EXISTS (SELECT 1 FROM payroll.run WHERE state IN ('APPROVED', 'PAID') AND id IN (before, after)) THEN
        IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'An approved pay run never changes'; END IF;
        -- Paying changes only the state, and does so before the run itself is marked as paid.
        IF TG_TABLE_NAME = 'payslip' AND to_jsonb(OLD) ->> 'state' = 'APPROVED' AND to_jsonb(NEW) ->> 'state' = 'PAID'
           AND EXISTS (SELECT 1 FROM payroll.run WHERE state = 'APPROVED' AND id = before) THEN may := may || ARRAY['state']; END IF;
        IF to_jsonb(OLD) - may <> to_jsonb(NEW) - may THEN RAISE EXCEPTION 'An approved pay run never changes'; END IF;
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON payroll.payslip FOR EACH ROW EXECUTE FUNCTION payroll.guard_part();
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON payroll.notice FOR EACH ROW EXECUTE FUNCTION payroll.guard_part();
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON payroll.run_skip FOR EACH ROW EXECUTE FUNCTION payroll.guard_part();
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON payroll.input FOR EACH ROW EXECUTE FUNCTION payroll.guard_part();
REVOKE UPDATE, DELETE ON payroll.look, payroll.loan_entry FROM modulyard_app;
REVOKE DELETE ON payroll.loan FROM modulyard_app;

CREATE INDEX ON payroll.run (company_id, starts_on);
CREATE INDEX ON payroll.payslip (company_id, employee_id, ends_on);
CREATE INDEX ON payroll.payslip USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.payslip USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON payroll.structure USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.rate USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.input_kind USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.tax_group USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.tax_rule USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON payroll.loan USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON payroll.notice (company_id, run_id);
CREATE INDEX ON payroll.look (company_id, employee_id, id DESC);
CREATE INDEX ON payroll.structure_line (company_id, parent_id);
CREATE INDEX ON payroll.structure_use (company_id, starts_on);
CREATE INDEX ON payroll.input (company_id, employee_id) WHERE run_id IS NULL;
CREATE INDEX ON payroll.loan (company_id, employee_id);
CREATE INDEX ON payroll.loan_entry (company_id, loan_id);
CREATE INDEX ON payroll.tax_band (company_id, parent_id);
CREATE INDEX ON payroll.tax_free (company_id, parent_id);
