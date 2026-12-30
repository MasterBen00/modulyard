CALL platform.open_module_schema('fieldservice');

CREATE TABLE fieldservice.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, page_open boolean NOT NULL DEFAULT false, note text, terms text, warranty_days int NOT NULL DEFAULT 90 CHECK (warranty_days BETWEEN 0 AND 3650),
    ahead_days int NOT NULL DEFAULT 14 CHECK (ahead_days BETWEEN 0 AND 120), round_minutes int NOT NULL DEFAULT 15 CHECK (round_minutes BETWEEN 1 AND 60), warehouse_id uuid,
    tell_planned boolean NOT NULL DEFAULT true, tell_day_before boolean NOT NULL DEFAULT true, tell_way boolean NOT NULL DEFAULT true, texts boolean NOT NULL DEFAULT false, signature boolean NOT NULL DEFAULT false, bill_done boolean NOT NULL DEFAULT false
);
-- What we come for: a repair, a yearly service. Says how long it takes, what is checked and what it costs.
CREATE TABLE fieldservice.kind (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), minutes int NOT NULL DEFAULT 60 CHECK (minutes BETWEEN 5 AND 1440), price numeric(18, 6) NOT NULL DEFAULT 0 CHECK (price >= 0), hour_price numeric(18, 6) CHECK (hour_price >= 0), item_id uuid, tax_group_id uuid,
    skills text[], about text, open boolean NOT NULL DEFAULT true, place int NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE fieldservice.kind_check (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    text text NOT NULL, must boolean NOT NULL DEFAULT false, UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES fieldservice.kind (company_id, id) ON DELETE CASCADE
);
-- Who goes out: when they work, what they can do, and the van with their parts.
CREATE TABLE fieldservice.worker (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, person_id uuid NOT NULL, skills text[], area text, starts text NOT NULL DEFAULT '08:00' CHECK (starts ~ '^([01]\d|2[0-3]):[0-5]\d$'), ends text NOT NULL DEFAULT '17:00' CHECK (ends ~ '^([01]\d|2[0-3]):[0-5]\d$'),
    days text[], warehouse_id uuid, plate text, note text, UNIQUE (company_id, id), CHECK (ends > starts)
);
CREATE TABLE fieldservice.site (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, address text NOT NULL, area text, person text, phone text, access text, lat numeric(9, 6) CHECK (lat BETWEEN -90 AND 90), lng numeric(9, 6) CHECK (lng BETWEEN -180 AND 180), note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), CHECK ((lat IS NULL) = (lng IS NULL))
);
-- What stands there: a boiler, a lift, an alarm.
CREATE TABLE fieldservice.equipment (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), site_id uuid NOT NULL, spot text, brand text, model text, serial text, installed_on date, warranty_until date, serviced_on date, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, site_id) REFERENCES fieldservice.site (company_id, id)
);
-- A service plan makes its visits and its charges by itself.
CREATE TABLE fieldservice.plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, contact_id uuid NOT NULL, site_id uuid NOT NULL, equipment_id uuid, kind_id uuid NOT NULL, worker_id uuid, state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'PAUSED', 'ENDED')),
    starts_on date NOT NULL, ends_on date, every_months int NOT NULL CHECK (every_months BETWEEN 1 AND 60), next_on date, price numeric(18, 6) NOT NULL DEFAULT 0 CHECK (price >= 0), tax_group_id uuid, bill_months int NOT NULL DEFAULT 12 CHECK (bill_months BETWEEN 1 AND 60), bill_on date,
    parts_free boolean NOT NULL DEFAULT false, calls_free boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, site_id) REFERENCES fieldservice.site (company_id, id),
    FOREIGN KEY (company_id, equipment_id) REFERENCES fieldservice.equipment (company_id, id), FOREIGN KEY (company_id, kind_id) REFERENCES fieldservice.kind (company_id, id), FOREIGN KEY (company_id, worker_id) REFERENCES fieldservice.worker (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id), CHECK (ends_on >= starts_on)
);
CREATE TABLE fieldservice.visit (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, contact_id uuid NOT NULL, site_id uuid NOT NULL, equipment_id uuid, kind_id uuid NOT NULL, state text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'PLANNED', 'ON_WAY', 'WORKING', 'DONE', 'CANCELLED')),
    priority text NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('NORMAL', 'SOON', 'NOW')), problem text, wish_on date, wish_part text CHECK (wish_part IN ('MORNING', 'AFTERNOON', 'ANY')), due_on date, worker_id uuid, starts_at timestamptz, minutes int NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    pays text NOT NULL DEFAULT 'CUSTOMER' CHECK (pays IN ('CUSTOMER', 'PLAN', 'WARRANTY')), plan_id uuid, again_id uuid, most numeric(18, 6) CHECK (most >= 0), total numeric(18, 6) NOT NULL DEFAULT 0, worth numeric(18, 6) NOT NULL DEFAULT 0, agreed numeric(18, 6), quoted_at timestamptz, answered_at timestamptz, answered_by text,
    way_at timestamptz, arrived_at timestamptz, done_at timestamptz, pause_minutes int NOT NULL DEFAULT 0 CHECK (pause_minutes >= 0), worked int CHECK (worked >= 0), outcome text CHECK (outcome IN ('FIXED', 'AGAIN', 'NOT_FIXED', 'NOBODY')), found text, advice text, signed_by text, warranty_until date,
    stars int CHECK (stars BETWEEN 1 AND 5), stars_text text, told_at timestamptz, online boolean NOT NULL DEFAULT false, note text, cancelled_why text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, site_id) REFERENCES fieldservice.site (company_id, id), FOREIGN KEY (company_id, equipment_id) REFERENCES fieldservice.equipment (company_id, id),
    FOREIGN KEY (company_id, kind_id) REFERENCES fieldservice.kind (company_id, id), FOREIGN KEY (company_id, worker_id) REFERENCES fieldservice.worker (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES fieldservice.plan (company_id, id), FOREIGN KEY (company_id, again_id) REFERENCES fieldservice.visit (company_id, id)
);
CREATE TABLE fieldservice.visit_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    kind text NOT NULL DEFAULT 'WORK' CHECK (kind IN ('WORK', 'PART', 'TIME', 'OTHER')), text text NOT NULL, item_id uuid, quantity numeric(18, 6) NOT NULL DEFAULT 1 CHECK (quantity > 0), price numeric(18, 6) NOT NULL DEFAULT 0, tax_group_id uuid, free boolean NOT NULL DEFAULT false, lots text[],
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE fieldservice.visit_check (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    text text NOT NULL, must boolean NOT NULL DEFAULT false, result text CHECK (result IN ('GOOD', 'BAD', 'NONE')), note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE
);
-- What happened, and the messages between us and the customer. The customer sees the open ones.
CREATE TABLE fieldservice.event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, visit_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(), kind text NOT NULL CHECK (kind IN ('STEP', 'TO', 'FROM', 'NOTE')), text text NOT NULL, user_id uuid, open boolean NOT NULL, seen_at timestamptz,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, visit_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE
);
CREATE TABLE fieldservice.photo (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, visit_id uuid NOT NULL, file_id uuid NOT NULL REFERENCES platform.stored_file ON DELETE CASCADE, moment text NOT NULL CHECK (moment IN ('BEFORE', 'WORK', 'AFTER', 'CUSTOMER', 'SIGNED')), open boolean NOT NULL DEFAULT true, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id), UNIQUE (company_id, file_id), FOREIGN KEY (company_id, visit_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE
);
-- Parts that left a van or a warehouse for a visit, or came back.
CREATE TABLE fieldservice.taken (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, visit_id uuid NOT NULL, item_id uuid NOT NULL, quantity numeric(18, 6) NOT NULL, lots text[] NOT NULL DEFAULT '{}', warehouse_id uuid, document_type text NOT NULL, document_id uuid NOT NULL, user_id uuid, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, visit_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE fieldservice.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, visit_id uuid NOT NULL, key uuid NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, key), UNIQUE (company_id, visit_id), FOREIGN KEY (company_id, visit_id) REFERENCES fieldservice.visit (company_id, id) ON DELETE CASCADE
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['kind', 'worker', 'site', 'equipment', 'plan', 'visit'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'fieldservice.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'fieldservice' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'fieldservice.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'fieldservice' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON fieldservice.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_worker_a_person ON fieldservice.worker (company_id, person_id) WHERE archived_at IS NULL;
CREATE INDEX ON fieldservice.site (company_id, contact_id);
CREATE INDEX ON fieldservice.equipment (company_id, site_id);
CREATE INDEX ON fieldservice.plan (company_id, next_on) WHERE state = 'ACTIVE';
CREATE INDEX ON fieldservice.plan (company_id, site_id);
CREATE INDEX ON fieldservice.visit (company_id, state);
CREATE INDEX ON fieldservice.visit (company_id, worker_id, starts_at);
CREATE INDEX ON fieldservice.visit (company_id, contact_id);
CREATE INDEX ON fieldservice.visit (company_id, site_id, starts_at);
CREATE INDEX ON fieldservice.visit (company_id, equipment_id);
CREATE INDEX ON fieldservice.visit (company_id, plan_id);
CREATE INDEX ON fieldservice.visit (company_id, done_at);
CREATE INDEX ON fieldservice.visit_line (company_id, item_id);
CREATE INDEX ON fieldservice.event (company_id, visit_id, at);
CREATE INDEX ON fieldservice.photo (company_id, visit_id);
CREATE INDEX ON fieldservice.taken (company_id, visit_id);
