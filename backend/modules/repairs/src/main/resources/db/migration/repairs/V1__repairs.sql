CALL platform.open_module_schema('repairs');

CREATE TABLE repairs.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, page_open boolean NOT NULL DEFAULT false, note text, track_open boolean NOT NULL DEFAULT true, terms text, warranty_days int NOT NULL DEFAULT 90 CHECK (warranty_days BETWEEN 0 AND 3650),
    check_fee numeric(18, 6) CHECK (check_fee >= 0), check_tax_id uuid, quote_days int NOT NULL DEFAULT 14 CHECK (quote_days BETWEEN 1 AND 365), remind_days int NOT NULL DEFAULT 7 CHECK (remind_days BETWEEN 1 AND 365),
    tell_steps boolean NOT NULL DEFAULT true, remind_mail boolean NOT NULL DEFAULT false, service_mail boolean NOT NULL DEFAULT false, pay_first boolean NOT NULL DEFAULT false, warehouse_id uuid, distance_unit text NOT NULL DEFAULT 'KM' CHECK (distance_unit IN ('KM', 'MI')),
    FOREIGN KEY (company_id, check_tax_id) REFERENCES catalogue.tax_group (company_id, id)
);
-- What people bring: phones, bikes, cars. Says what is written down and checked.
CREATE TABLE repairs.kind (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), number_name text, plate boolean NOT NULL DEFAULT false, meter text NOT NULL DEFAULT 'NONE' CHECK (meter IN ('NONE', 'DISTANCE', 'HOURS')), asks_code boolean NOT NULL DEFAULT false,
    service_months int CHECK (service_months > 0), service_meter int CHECK (service_meter > 0), warranty_days int CHECK (warranty_days >= 0), things text[], open boolean NOT NULL DEFAULT true, place int NOT NULL DEFAULT 0,
    UNIQUE (company_id, id)
);
CREATE TABLE repairs.kind_check (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    text text NOT NULL, moment text NOT NULL DEFAULT 'BOTH' CHECK (moment IN ('IN', 'OUT', 'BOTH')), UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES repairs.kind (company_id, id) ON DELETE CASCADE
);
CREATE TABLE repairs.device (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, contact_id uuid NOT NULL, kind_id uuid NOT NULL, brand text, model text, serial text, plate text, colour text, year int, bought_on date, warranty_until date, meter int CHECK (meter >= 0), meter_on date,
    service_on date, service_meter int CHECK (service_meter > 0), service_for date, reminders boolean NOT NULL DEFAULT true, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, kind_id) REFERENCES repairs.kind (company_id, id)
);
-- The price list: what often breaks, what it costs, and which parts it needs.
CREATE TABLE repairs.fault (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind_id uuid NOT NULL, model text, about text, price numeric(18, 6) NOT NULL DEFAULT 0 CHECK (price >= 0), price_from boolean NOT NULL DEFAULT false, item_id uuid, tax_group_id uuid, minutes int CHECK (minutes >= 0), warranty_days int CHECK (warranty_days >= 0), open boolean NOT NULL DEFAULT true, place int NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, kind_id) REFERENCES repairs.kind (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE repairs.fault_part (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    item_id uuid NOT NULL, quantity numeric(18, 6) NOT NULL CHECK (quantity > 0), price numeric(18, 6) CHECK (price >= 0),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES repairs.fault (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE repairs.job (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, contact_id uuid NOT NULL, device_id uuid NOT NULL, state text NOT NULL DEFAULT 'RECEIVED' CHECK (state IN ('BOOKED', 'RECEIVED', 'CHECKING', 'QUOTED', 'AGREED', 'PARTS', 'WORKING', 'TESTING', 'READY', 'RETURNED', 'CANCELLED')),
    outcome text CHECK (outcome IN ('FIXED', 'NOT_FIXED', 'DECLINED', 'KEPT')), priority text NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('NORMAL', 'SOON', 'NOW')), how text NOT NULL DEFAULT 'COUNTER' CHECK (how IN ('COUNTER', 'POST', 'PICKUP', 'VISIT')),
    comes_at timestamptz, received_at timestamptz, promised_at timestamptz, technician_id uuid, shelf text, problem text NOT NULL, things text[], code text, meter int CHECK (meter >= 0),
    most numeric(18, 6) CHECK (most >= 0), again_id uuid, warranty text NOT NULL DEFAULT 'NONE' CHECK (warranty IN ('NONE', 'OURS', 'MAKER')), found text, advice text, note text,
    worth numeric(18, 6) NOT NULL DEFAULT 0, total numeric(18, 6) NOT NULL DEFAULT 0, agreed numeric(18, 6), quoted_at timestamptz, quote_until date, answered_at timestamptz, answered_by text, asked_at timestamptz,
    ready_at timestamptz, reminded_at timestamptz, reminders int NOT NULL DEFAULT 0, returned_at timestamptz, given_to text, warranty_until date, warranty_days int CHECK (warranty_days >= 0), stars int CHECK (stars BETWEEN 1 AND 5), stars_text text, online boolean NOT NULL DEFAULT false, moved_at timestamptz NOT NULL DEFAULT now(), billed boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, device_id) REFERENCES repairs.device (company_id, id), FOREIGN KEY (company_id, again_id) REFERENCES repairs.job (company_id, id)
);
CREATE TABLE repairs.job_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    kind text NOT NULL DEFAULT 'WORK' CHECK (kind IN ('WORK', 'PART', 'OTHER')), text text NOT NULL, item_id uuid, quantity numeric(18, 6) NOT NULL DEFAULT 1 CHECK (quantity > 0), price numeric(18, 6) NOT NULL DEFAULT 0, tax_group_id uuid, free boolean NOT NULL DEFAULT false, optional boolean NOT NULL DEFAULT false,
    answer text NOT NULL DEFAULT 'OPEN' CHECK (answer IN ('OPEN', 'YES', 'NO')), lots text[], fault_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id), FOREIGN KEY (company_id, fault_id) REFERENCES repairs.fault (company_id, id)
);
-- How it looked when it came in, and what was tested before it went out.
CREATE TABLE repairs.job_check (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    text text NOT NULL, before text CHECK (before IN ('GOOD', 'WORN', 'BAD', 'UNKNOWN')), after text CHECK (after IN ('GOOD', 'WORN', 'BAD', 'UNKNOWN')), note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE
);
-- What happened, and the messages between the shop and the customer. The customer sees the open ones.
CREATE TABLE repairs.event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, job_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(), kind text NOT NULL CHECK (kind IN ('STEP', 'TO', 'FROM', 'NOTE')), text text NOT NULL, user_id uuid, open boolean NOT NULL DEFAULT false, seen_at timestamptz,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE
);
CREATE TABLE repairs.photo (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, job_id uuid NOT NULL, file_id uuid NOT NULL REFERENCES platform.stored_file ON DELETE CASCADE, moment text NOT NULL DEFAULT 'BEFORE' CHECK (moment IN ('BEFORE', 'WORK', 'AFTER', 'SIGNED_IN', 'SIGNED_OUT', 'CUSTOMER')), open boolean NOT NULL DEFAULT false, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id), UNIQUE (company_id, file_id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE
);
-- Parts that left the stock for a job, or came back.
CREATE TABLE repairs.taken (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, job_id uuid NOT NULL, item_id uuid NOT NULL, quantity numeric(18, 6) NOT NULL, lots text[] NOT NULL DEFAULT '{}', warehouse_id uuid, document_type text, document_id uuid, at timestamptz NOT NULL DEFAULT now(), user_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE repairs.work (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, job_id uuid NOT NULL, person_id uuid NOT NULL, started_at timestamptz NOT NULL, ended_at timestamptz, minutes int CHECK (minutes >= 0), text text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id), CHECK (ended_at IS NULL OR ended_at >= started_at)
);
-- Things we lend while the own one is here.
CREATE TABLE repairs.loaner (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind_id uuid, serial text, broken boolean NOT NULL DEFAULT false, things text, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, kind_id) REFERENCES repairs.kind (company_id, id)
);
CREATE TABLE repairs.loan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, loaner_id uuid NOT NULL, job_id uuid NOT NULL, out_on date NOT NULL, due_on date, state text NOT NULL DEFAULT 'OUT' CHECK (state IN ('OUT', 'BACK')), back_on date, looked text, back_looked text, damaged boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, loaner_id) REFERENCES repairs.loaner (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id), CHECK (back_on IS NULL OR back_on >= out_on)
);
-- The address of the page of a repair.
CREATE TABLE repairs.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, job_id uuid NOT NULL, key uuid NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, key), UNIQUE (company_id, job_id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['kind', 'device', 'fault', 'job', 'work', 'loaner', 'loan'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'repairs.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'repairs' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'repairs.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'repairs' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON repairs.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_open_job_a_device ON repairs.job (company_id, device_id) WHERE state NOT IN ('RETURNED', 'CANCELLED') AND archived_at IS NULL;
CREATE UNIQUE INDEX one_loan_a_loaner ON repairs.loan (company_id, loaner_id) WHERE state = 'OUT' AND archived_at IS NULL;
CREATE UNIQUE INDEX one_clock_a_person ON repairs.work (company_id, person_id) WHERE ended_at IS NULL AND archived_at IS NULL;
CREATE INDEX ON repairs.device (company_id, contact_id);
CREATE INDEX ON repairs.device (company_id, lower(serial));
CREATE INDEX ON repairs.device (company_id, service_on);
CREATE INDEX ON repairs.fault (company_id, kind_id);
CREATE INDEX ON repairs.job (company_id, state);
CREATE INDEX ON repairs.job (company_id, contact_id);
CREATE INDEX ON repairs.job (company_id, device_id, received_at);
CREATE INDEX ON repairs.job (company_id, returned_at);
CREATE INDEX ON repairs.job_line (company_id, item_id);
CREATE INDEX ON repairs.job_line (company_id, fault_id);
CREATE INDEX ON repairs.event (company_id, job_id, at);
CREATE INDEX ON repairs.photo (company_id, job_id);
CREATE INDEX ON repairs.taken (company_id, job_id);
CREATE INDEX ON repairs.work (company_id, job_id);
CREATE INDEX ON repairs.loan (company_id, job_id);
