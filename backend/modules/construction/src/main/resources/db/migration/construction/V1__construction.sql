CALL platform.open_module_schema('construction');

-- What new estimates begin with.
CREATE TABLE construction.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, overhead numeric(6, 2) NOT NULL DEFAULT 10 CHECK (overhead BETWEEN 0 AND 200), risk numeric(6, 2) NOT NULL DEFAULT 3 CHECK (risk BETWEEN 0 AND 200), profit numeric(6, 2) NOT NULL DEFAULT 8 CHECK (profit BETWEEN 0 AND 200),
    valid_days int NOT NULL DEFAULT 30 CHECK (valid_days BETWEEN 1 AND 365), hold_percent numeric(5, 2) NOT NULL DEFAULT 0 CHECK (hold_percent BETWEEN 0 AND 50), terms text
);
-- What an hour, a bag or a machine costs.
CREATE TABLE construction.resource (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), code text, kind text NOT NULL CHECK (kind IN ('LABOUR', 'MATERIAL', 'PLANT', 'SUBCONTRACT', 'OTHER')),
    unit text NOT NULL CHECK (btrim(unit) <> ''), cost numeric(18, 6) NOT NULL DEFAULT 0 CHECK (cost >= 0), waste numeric(6, 2) NOT NULL DEFAULT 0 CHECK (waste BETWEEN 0 AND 200), item_id uuid, checked_on date, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- One unit of work, and what goes into it.
CREATE TABLE construction.rate (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, code text NOT NULL CHECK (btrim(code) <> ''), name text NOT NULL CHECK (btrim(name) <> ''), section text, unit text NOT NULL CHECK (btrim(unit) <> ''),
    cost numeric(18, 6) NOT NULL DEFAULT 0, hours numeric(18, 6) NOT NULL DEFAULT 0, note text, UNIQUE (company_id, id)
);
CREATE TABLE construction.rate_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, resource_id uuid NOT NULL, quantity numeric(18, 6) NOT NULL CHECK (quantity > 0),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.rate (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, resource_id) REFERENCES construction.resource (company_id, id)
);
CREATE TABLE construction.estimate (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, address text, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'WON', 'LOST')),
    due_on date, valid_until date, overhead numeric(6, 2) NOT NULL DEFAULT 0 CHECK (overhead BETWEEN 0 AND 200), risk numeric(6, 2) NOT NULL DEFAULT 0 CHECK (risk BETWEEN 0 AND 200), profit numeric(6, 2) NOT NULL DEFAULT 0 CHECK (profit BETWEEN 0 AND 200),
    cost numeric(18, 6) NOT NULL DEFAULT 0, total numeric(18, 6) NOT NULL DEFAULT 0, hours numeric(18, 6) NOT NULL DEFAULT 0, intro text, terms text, note text, before_id uuid, project_id uuid, sent_at timestamptz, answered_at timestamptz, answered_by text, lost_why text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, before_id) REFERENCES construction.estimate (company_id, id), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CREATE TABLE construction.estimate_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, section text, rate_id uuid, code text NOT NULL, name text NOT NULL, unit text NOT NULL, quantity numeric(18, 6) NOT NULL CHECK (quantity > 0),
    cost numeric(18, 6) NOT NULL DEFAULT 0 CHECK (cost >= 0), own_price numeric(18, 6) CHECK (own_price >= 0), price numeric(18, 6) NOT NULL DEFAULT 0 CHECK (price >= 0), hours numeric(18, 6) NOT NULL DEFAULT 0, optional boolean NOT NULL DEFAULT false, chosen boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.estimate (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, rate_id) REFERENCES construction.rate (company_id, id)
);
-- Machines of our own and hired ones.
CREATE TABLE construction.machine (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), number text, ownership text NOT NULL DEFAULT 'OWN' CHECK (ownership IN ('OWN', 'HIRED')), contact_id uuid, state text NOT NULL DEFAULT 'READY' CHECK (state IN ('READY', 'BROKEN', 'BACK')),
    hour_cost numeric(18, 6) NOT NULL DEFAULT 0 CHECK (hour_cost >= 0), idle_cost numeric(18, 6) NOT NULL DEFAULT 0 CHECK (idle_cost >= 0), hired_from date, hired_until date, check_on date, project_id uuid, note text, CHECK (hired_until >= hired_from),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
-- Who and which machine worked on what, for how long, and how much got done.
CREATE TABLE construction.sheet (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, date date NOT NULL, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'APPROVED')), hours numeric(18, 6) NOT NULL DEFAULT 0, cost numeric(18, 6) NOT NULL DEFAULT 0, note text,
    approved_by uuid REFERENCES platform.app_user, approved_at timestamptz, UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
CREATE TABLE construction.sheet_labour (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, name text NOT NULL, resource_id uuid, contact_id uuid, work_item_id uuid, people numeric(8, 2) NOT NULL CHECK (people > 0), hours numeric(8, 2) NOT NULL CHECK (hours > 0 AND hours <= 24), cost numeric(18, 6) NOT NULL DEFAULT 0 CHECK (cost >= 0),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.sheet (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, resource_id) REFERENCES construction.resource (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
CREATE TABLE construction.sheet_machine (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, machine_id uuid NOT NULL, work_item_id uuid, hours numeric(8, 2) NOT NULL DEFAULT 0 CHECK (hours BETWEEN 0 AND 24), idle numeric(8, 2) NOT NULL DEFAULT 0 CHECK (idle BETWEEN 0 AND 24), cost numeric(18, 6) NOT NULL DEFAULT 0, idle_cost numeric(18, 6) NOT NULL DEFAULT 0, CHECK (hours + idle <= 24),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.sheet (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, machine_id) REFERENCES construction.machine (company_id, id), FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
CREATE TABLE construction.sheet_done (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, work_item_id uuid NOT NULL, quantity numeric(18, 6) NOT NULL CHECK (quantity > 0), place text, measurement_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.sheet (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id), FOREIGN KEY (company_id, measurement_id) REFERENCES projects.measurement (company_id, id)
);
-- Every revision is a drawing of its own. Only the newest is the one to build from.
CREATE TABLE construction.drawing (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, project_id uuid NOT NULL, code text NOT NULL CHECK (btrim(code) <> ''), name text NOT NULL CHECK (btrim(name) <> ''), trade text, revision text NOT NULL CHECK (btrim(revision) <> ''), issued_on date NOT NULL, state text NOT NULL DEFAULT 'CURRENT' CHECK (state IN ('CURRENT', 'REPLACED')), file uuid REFERENCES platform.stored_file, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
-- What we have to know from the architect, the client or an engineer.
CREATE TABLE construction.question (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), text text NOT NULL, contact_id uuid NOT NULL, drawing_id uuid, work_item_id uuid, needed_by date, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'ANSWERED', 'CLOSED')),
    sent_at timestamptz, answer text, answered_by text, answered_at timestamptz, extra_days int CHECK (extra_days >= 0), changes_cost boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, drawing_id) REFERENCES construction.drawing (company_id, id), FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
-- More, less or other work than was agreed.
CREATE TABLE construction.variation (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), reason text NOT NULL CHECK (reason IN ('CLIENT', 'DESIGN', 'GROUND', 'RULES', 'OURS', 'OTHER')), text text, question_id uuid, days int NOT NULL DEFAULT 0 CHECK (days BETWEEN -365 AND 3650),
    total numeric(18, 6) NOT NULL DEFAULT 0, cost numeric(18, 6) NOT NULL DEFAULT 0, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'AGREED', 'REFUSED')), sent_at timestamptz, answered_at timestamptz, answered_by text, refused_why text, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id), FOREIGN KEY (company_id, question_id) REFERENCES construction.question (company_id, id)
);
CREATE TABLE construction.variation_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, work_item_id uuid, code text, name text NOT NULL, unit text NOT NULL, quantity numeric(18, 6) NOT NULL CHECK (quantity <> 0), price numeric(18, 6) NOT NULL CHECK (price >= 0), cost numeric(18, 6) CHECK (cost >= 0),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.variation (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, work_item_id) REFERENCES projects.work_item (company_id, id)
);
CREATE TABLE construction.defect (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), place text, stage text NOT NULL DEFAULT 'BUILDING' CHECK (stage IN ('BUILDING', 'HANDOVER', 'WARRANTY')), urgent boolean NOT NULL DEFAULT false, contact_id uuid, due_on date,
    state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'FIXED', 'DONE')), photo uuid REFERENCES platform.stored_file, fixed_photo uuid REFERENCES platform.stored_file, drawing_id uuid, x numeric(6, 5) CHECK (x BETWEEN 0 AND 1), y numeric(6, 5) CHECK (y BETWEEN 0 AND 1), told_at timestamptz, fixed_at timestamptz, fixed_note text, done_at timestamptz, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK ((x IS NULL) = (y IS NULL)), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, drawing_id) REFERENCES construction.drawing (company_id, id)
);
CREATE TABLE construction.checklist (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL DEFAULT 'QUALITY' CHECK (kind IN ('QUALITY', 'SAFETY')), UNIQUE (company_id, id)
);
CREATE TABLE construction.checklist_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, text text NOT NULL, must boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.checklist (company_id, id) ON DELETE CASCADE
);
CREATE TABLE construction.inspection (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, checklist_id uuid NOT NULL, place text, date date NOT NULL, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')), bad int NOT NULL DEFAULT 0, done_by uuid REFERENCES platform.app_user, done_at timestamptz, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id), FOREIGN KEY (company_id, checklist_id) REFERENCES construction.checklist (company_id, id)
);
CREATE TABLE construction.inspection_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, text text NOT NULL, must boolean NOT NULL DEFAULT false, result text CHECK (result IN ('GOOD', 'BAD', 'NONE')), note text, defect_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES construction.inspection (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, defect_id) REFERENCES construction.defect (company_id, id)
);
-- Accidents, close calls, and the talks that should prevent them.
CREATE TABLE construction.incident (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, project_id uuid NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL CHECK (kind IN ('ACCIDENT', 'NEAR_MISS', 'DAMAGE', 'TALK')), date date NOT NULL, text text, people text, count int CHECK (count >= 0), lost_days int NOT NULL DEFAULT 0 CHECK (lost_days >= 0), reported boolean NOT NULL DEFAULT false,
    action text, action_by_id uuid REFERENCES platform.app_user, due_on date, photo uuid REFERENCES platform.stored_file, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, project_id) REFERENCES projects.project (company_id, id)
);
-- The secret address of an estimate, a question, a variation or a defect.
CREATE TABLE construction.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, record_type text NOT NULL, record_id uuid NOT NULL, key uuid NOT NULL DEFAULT gen_random_uuid(), seen_at timestamptz, UNIQUE (company_id, key), UNIQUE (company_id, record_type, record_id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['resource', 'rate', 'estimate', 'machine', 'sheet', 'drawing', 'question', 'variation', 'defect', 'checklist', 'inspection', 'incident'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'construction.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'construction' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'construction.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'construction' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON construction.%I (company_id, parent_id, position)', t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'construction' AND column_name = 'project_id' LOOP
        EXECUTE format('CREATE INDEX ON construction.%I (company_id, project_id)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX rate_code_once ON construction.rate (company_id, lower(code)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX drawing_revision_once ON construction.drawing (company_id, project_id, lower(code), lower(revision)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX drawing_current_once ON construction.drawing (company_id, project_id, lower(code)) WHERE archived_at IS NULL AND state = 'CURRENT';
CREATE INDEX ON construction.rate_line (company_id, resource_id);
CREATE INDEX ON construction.sheet_labour (company_id, work_item_id);
CREATE INDEX ON construction.sheet_machine (company_id, work_item_id);
CREATE INDEX ON construction.sheet_machine (company_id, machine_id);
CREATE INDEX ON construction.sheet_done (company_id, work_item_id);
CREATE INDEX ON construction.defect (company_id, state);
CREATE INDEX ON construction.defect (company_id, contact_id);
CREATE INDEX ON construction.estimate (company_id, contact_id);
