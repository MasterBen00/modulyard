-- What somebody gets when they leave. The amounts themselves become extra pay in their last run.
CREATE TABLE payroll.leaving_rule (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    reason        text    NOT NULL CHECK (reason IN ('RESIGNED', 'ENDED', 'REDUNDANT', 'HEALTH', 'MISCONDUCT', 'SERIOUS', 'RETIRED', 'DIED')),
    starts_on     date    NOT NULL,
    notice_month  integer NOT NULL DEFAULT 0 CHECK (notice_month BETWEEN 0 AND 730),
    notice_other  integer NOT NULL DEFAULT 0 CHECK (notice_other BETWEEN 0 AND 730),
    least_years   numeric NOT NULL DEFAULT 0 CHECK (least_years BETWEEN 0 AND 60),
    half_counts   boolean NOT NULL DEFAULT false,
    leave_type_id uuid,
    source        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, leave_type_id) REFERENCES hr.leave_type (company_id, id)
);
CREATE TABLE payroll.leaving_band (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    years      numeric NOT NULL CHECK (years >= 0),
    longer     boolean NOT NULL DEFAULT false,
    days       numeric NOT NULL CHECK (days BETWEEN 0 AND 365),
    FOREIGN KEY (company_id, parent_id) REFERENCES payroll.leaving_rule (company_id, id)
);
CALL platform.make_record_table('payroll.leaving_rule');
CALL platform.protect_company_table('payroll.leaving_rule');
CALL platform.protect_company_table('payroll.leaving_band');
CREATE UNIQUE INDEX ON payroll.leaving_rule (company_id, reason, starts_on) WHERE archived_at IS NULL;
