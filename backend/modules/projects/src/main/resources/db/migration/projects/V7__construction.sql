-- Building work: priced work items, what was measured on site, a diary, and subcontractors whose money is partly held back.
ALTER TABLE projects.project DROP CONSTRAINT IF EXISTS project_billing_check;
ALTER TABLE projects.project ADD CONSTRAINT project_billing_check CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'PREPAID', 'MEASURED', 'NONE'));
ALTER TABLE projects.template DROP CONSTRAINT template_billing_check;
ALTER TABLE projects.template ADD CONSTRAINT template_billing_check CHECK (billing IN ('TIME', 'FIXED', 'MILESTONE', 'PREPAID', 'MEASURED', 'NONE'));
ALTER TABLE projects.project ADD COLUMN hold_percent numeric CHECK (hold_percent >= 0 AND hold_percent <= 50), ADD COLUMN hold_until date;
ALTER TABLE projects.settings ADD COLUMN client_held_account_id uuid, ADD COLUMN held_account_id uuid,
    ADD FOREIGN KEY (company_id, client_held_account_id) REFERENCES accounting.account (company_id, id), ADD FOREIGN KEY (company_id, held_account_id) REFERENCES accounting.account (company_id, id);

CREATE TABLE projects.work_item (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    project_id  uuid    NOT NULL,
    code        text    NOT NULL CHECK (btrim(code) <> ''),
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    section     text,
    unit        text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity >= 0),
    price       numeric CHECK (price >= 0),
    cost_price  numeric CHECK (cost_price >= 0),
    measured    numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CALL platform.make_record_table('projects.work_item');
CREATE UNIQUE INDEX work_item_code ON projects.work_item (company_id, project_id, lower(code)) WHERE archived_at IS NULL;
CALL platform.protect_company_table('projects.work_item');

CREATE TABLE projects.measurement (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    number      text NOT NULL,
    project_id  uuid NOT NULL,
    date        date NOT NULL,
    note        text,
    state       text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'APPROVED')),
    UNIQUE (company_id, id), UNIQUE (company_id, number),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CALL platform.make_record_table('projects.measurement');
CREATE INDEX ON projects.measurement (company_id, project_id);
CALL platform.protect_company_table('projects.measurement');
CREATE TABLE projects.measurement_line (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    work_item_id uuid    NOT NULL,
    place        text,
    pieces       numeric,
    length       numeric,
    width        numeric,
    height       numeric,
    quantity     numeric NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.measurement (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
CREATE INDEX ON projects.measurement_line (company_id, parent_id);
CREATE INDEX ON projects.measurement_line (company_id, work_item_id);
CALL platform.protect_company_table('projects.measurement_line');

CREATE TABLE projects.site_day (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    project_id  uuid NOT NULL,
    date        date NOT NULL,
    weather     text CHECK (weather IN ('DRY', 'RAIN', 'STORM', 'SNOW', 'HOT', 'COLD')),
    temperature numeric,
    work        text,
    deliveries  text,
    visitors    text,
    safety      text,
    stopped     text,
    lost_hours  numeric CHECK (lost_hours >= 0),
    people      numeric NOT NULL DEFAULT 0,
    hours       numeric NOT NULL DEFAULT 0,
    state       text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'SIGNED')),
    signed_by   uuid REFERENCES platform.app_user,
    signed_at   timestamptz,
    UNIQUE (company_id, id),
    CHECK ((state = 'SIGNED') = (signed_at IS NOT NULL)),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CALL platform.make_record_table('projects.site_day');
CREATE UNIQUE INDEX site_day_once ON projects.site_day (company_id, project_id, date) WHERE archived_at IS NULL;
CALL platform.protect_company_table('projects.site_day');
CREATE TABLE projects.site_crew (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    contact_id uuid,
    people     numeric NOT NULL CHECK (people > 0),
    hours      numeric NOT NULL CHECK (hours >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.site_day (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON projects.site_crew (company_id, parent_id);
CALL platform.protect_company_table('projects.site_crew');

CREATE TABLE projects.subcontract (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    number       text NOT NULL,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    project_id   uuid NOT NULL,
    contact_id   uuid NOT NULL,
    account_id   uuid,
    starts_on    date,
    ends_on      date,
    hold_percent numeric NOT NULL DEFAULT 0 CHECK (hold_percent >= 0 AND hold_percent <= 50),
    hold_until   date,
    terms        text,
    total        numeric NOT NULL DEFAULT 0,
    state        text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')),
    UNIQUE (company_id, id), UNIQUE (company_id, number),
    FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CALL platform.make_record_table('projects.subcontract');
CREATE INDEX ON projects.subcontract (company_id, project_id);
CALL platform.protect_company_table('projects.subcontract');
CREATE TABLE projects.subcontract_line (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    work_item_id uuid,
    name         text    NOT NULL,
    unit         text,
    quantity     numeric NOT NULL CHECK (quantity > 0),
    price        numeric NOT NULL CHECK (price >= 0),
    done         numeric NOT NULL DEFAULT 0 CHECK (done >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES projects.subcontract (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
CREATE INDEX ON projects.subcontract_line (company_id, parent_id);
CALL platform.protect_company_table('projects.subcontract_line');
