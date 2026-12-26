-- Hours a client pays ahead: a block at once, or some every month.
ALTER TABLE projects.project DROP CONSTRAINT project_billing_check, ADD CONSTRAINT project_billing_check CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'PREPAID', 'NONE'));
ALTER TABLE projects.template DROP CONSTRAINT template_billing_check, ADD CONSTRAINT template_billing_check CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'PREPAID', 'NONE'));
CREATE TABLE projects.hour_pack (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    project_id uuid    NOT NULL,
    hours      numeric NOT NULL CHECK (hours > 0),
    price      numeric NOT NULL CHECK (price >= 0),
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    monthly    boolean NOT NULL DEFAULT false,
    carry      boolean NOT NULL DEFAULT false,
    -- What is not used in a month can be used in the month after it.
    usable_until date  NOT NULL,
    renewed    boolean NOT NULL DEFAULT false,
    invoice_id uuid,
    note       text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on AND usable_until >= ends_on),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE INDEX ON projects.hour_pack (company_id, project_id);
CALL platform.make_record_table('projects.hour_pack');
CALL platform.protect_company_table('projects.hour_pack');
