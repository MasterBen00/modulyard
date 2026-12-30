CALL platform.open_module_schema('pharmacy');

CREATE TABLE pharmacy.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, valid_days int NOT NULL DEFAULT 180 CHECK (valid_days BETWEEN 1 AND 730), remind_days int NOT NULL DEFAULT 5 CHECK (remind_days BETWEEN 0 AND 60), warehouse_id uuid, label_note text,
    second_person boolean NOT NULL DEFAULT false, fee numeric NOT NULL DEFAULT 0 CHECK (fee >= 0), remind boolean NOT NULL DEFAULT true, texts boolean NOT NULL DEFAULT false
);
-- What works in a medicine.
CREATE TABLE pharmacy.substance (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), family text, note text, UNIQUE (company_id, id)
);
-- Two that should not come together, as the pharmacist wrote it down. The app knows no others.
CREATE TABLE pharmacy.interaction (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, first_id uuid NOT NULL, second_id uuid NOT NULL, severity text NOT NULL CHECK (severity IN ('AVOID', 'CARE')), text text NOT NULL CHECK (btrim(text) <> ''), source text,
    UNIQUE (company_id, id), CHECK (first_id <> second_id), FOREIGN KEY (company_id, first_id) REFERENCES pharmacy.substance (company_id, id), FOREIGN KEY (company_id, second_id) REFERENCES pharmacy.substance (company_id, id)
);
-- What a pharmacy has to know about an item it sells.
CREATE TABLE pharmacy.medicine (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, item_id uuid NOT NULL, supply text NOT NULL CHECK (supply IN ('FREE', 'PHARMACIST', 'PRESCRIPTION')), controlled boolean NOT NULL DEFAULT false, cold boolean NOT NULL DEFAULT false,
    form text, strength text, min_age int CHECK (min_age BETWEEN 0 AND 120), most numeric CHECK (most > 0), usual_dose text, warnings text, leaflet uuid, place text, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE pharmacy.medicine_substance (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, substance_id uuid NOT NULL, amount text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.medicine (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, substance_id) REFERENCES pharmacy.substance (company_id, id)
);
-- An insurer or fund that pays a part.
CREATE TABLE pharmacy.plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, patient_percent numeric NOT NULL DEFAULT 0 CHECK (patient_percent BETWEEN 0 AND 100), patient_fixed numeric NOT NULL DEFAULT 0 CHECK (patient_fixed >= 0),
    everything boolean NOT NULL DEFAULT true, claim_days int NOT NULL DEFAULT 30 CHECK (claim_days BETWEEN 1 AND 365), note text, UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE pharmacy.plan_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, medicine_id uuid NOT NULL, covered boolean NOT NULL DEFAULT true, most numeric CHECK (most >= 0), patient_percent numeric CHECK (patient_percent BETWEEN 0 AND 100),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.plan (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, medicine_id) REFERENCES pharmacy.medicine (company_id, id)
);
CREATE TABLE pharmacy.patient (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, contact_id uuid NOT NULL, born_on date, no_allergies boolean NOT NULL DEFAULT false, conditions text, plan_id uuid, member_number text, remind boolean NOT NULL DEFAULT true, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES pharmacy.plan (company_id, id)
);
CREATE TABLE pharmacy.patient_allergy (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, substance_id uuid NOT NULL, text text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.patient (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, substance_id) REFERENCES pharmacy.substance (company_id, id)
);
-- Medicines from elsewhere, so that they count in the checks.
CREATE TABLE pharmacy.patient_takes (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, substance_id uuid NOT NULL, text text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.patient (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, substance_id) REFERENCES pharmacy.substance (company_id, id)
);
CREATE TABLE pharmacy.prescriber (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), licence text, practice text, phone text, email text, contact_id uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE pharmacy.prescription (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, patient_id uuid NOT NULL, contact_id uuid NOT NULL, prescriber_id uuid NOT NULL, date date NOT NULL, valid_until date NOT NULL, plan_id uuid, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'CANCELLED')),
    paper uuid, outside_number text, next_on date, reminded_on date, note text, UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK (valid_until >= date),
    FOREIGN KEY (company_id, patient_id) REFERENCES pharmacy.patient (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, prescriber_id) REFERENCES pharmacy.prescriber (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES pharmacy.plan (company_id, id)
);
CREATE TABLE pharmacy.prescription_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, medicine_id uuid NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), dose text NOT NULL CHECK (btrim(dose) <> ''), days int CHECK (days BETWEEN 1 AND 730),
    refills int NOT NULL DEFAULT 0 CHECK (refills BETWEEN 0 AND 99), no_swap boolean NOT NULL DEFAULT false, used numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.prescription (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, medicine_id) REFERENCES pharmacy.medicine (company_id, id)
);
CREATE TABLE pharmacy.claim (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, plan_id uuid NOT NULL, until date NOT NULL, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'SENT', 'CANCELLED')), total numeric NOT NULL DEFAULT 0, fills int NOT NULL DEFAULT 0, sent_at timestamptz, invoice_id uuid, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, plan_id) REFERENCES pharmacy.plan (company_id, id)
);
-- Medicines that are made ready for somebody and handed out once.
CREATE TABLE pharmacy.fill (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, prescription_id uuid NOT NULL, patient_id uuid NOT NULL, contact_id uuid NOT NULL, date date NOT NULL, state text NOT NULL DEFAULT 'PREPARING' CHECK (state IN ('PREPARING', 'READY', 'GIVEN', 'CANCELLED')),
    total numeric NOT NULL DEFAULT 0, patient_pays numeric NOT NULL DEFAULT 0, plan_pays numeric NOT NULL DEFAULT 0, plan_id uuid, claim_id uuid, refused_why text, prepared_by uuid, checked_by uuid, checked_at timestamptz, given_by uuid, given_at timestamptz, given_to text, proof text, explained boolean NOT NULL DEFAULT false, signature text, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, prescription_id) REFERENCES pharmacy.prescription (company_id, id), FOREIGN KEY (company_id, patient_id) REFERENCES pharmacy.patient (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES pharmacy.plan (company_id, id), FOREIGN KEY (company_id, claim_id) REFERENCES pharmacy.claim (company_id, id)
);
CREATE TABLE pharmacy.fill_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, rx_line_id text NOT NULL, medicine_id uuid NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), dose text NOT NULL, days int, lots text[],
    price numeric NOT NULL DEFAULT 0 CHECK (price >= 0), patient_pays numeric NOT NULL DEFAULT 0, plan_pays numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES pharmacy.fill (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, medicine_id) REFERENCES pharmacy.medicine (company_id, id)
);
-- What the checks found, and what the pharmacist decided. It stays, also when the settings change later.
CREATE TABLE pharmacy.finding (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, fill_id uuid NOT NULL, kind text NOT NULL, serious boolean NOT NULL, text text NOT NULL, answer text, answered_by uuid, answered_at timestamptz,
    UNIQUE (company_id, fill_id, kind, text), FOREIGN KEY (company_id, fill_id) REFERENCES pharmacy.fill (company_id, id) ON DELETE CASCADE
);
CREATE TABLE pharmacy.taken (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, fill_id uuid NOT NULL, item_id uuid NOT NULL, quantity numeric NOT NULL, lots text[] NOT NULL DEFAULT '{}', warehouse_id uuid, document_type text, document_id uuid, at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, fill_id) REFERENCES pharmacy.fill (company_id, id)
);
-- The book of controlled medicines. Lines are added and never changed.
CREATE TABLE pharmacy.register (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, medicine_id uuid NOT NULL, place int NOT NULL, at timestamptz NOT NULL DEFAULT now(), kind text NOT NULL CHECK (kind IN ('IN', 'OUT', 'BACK', 'COUNT', 'DESTROYED')), change numeric NOT NULL, balance numeric NOT NULL CHECK (balance >= 0),
    fill_id uuid, text text, witness text, user_id uuid, UNIQUE (company_id, medicine_id, place), FOREIGN KEY (company_id, medicine_id) REFERENCES pharmacy.medicine (company_id, id), FOREIGN KEY (company_id, fill_id) REFERENCES pharmacy.fill (company_id, id)
);
CREATE TABLE pharmacy.fridge (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), lowest numeric NOT NULL, highest numeric NOT NULL, every_hours int NOT NULL DEFAULT 24 CHECK (every_hours BETWEEN 1 AND 168), note text, UNIQUE (company_id, id), CHECK (highest > lowest)
);
CREATE TABLE pharmacy.reading (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, fridge_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(), degrees numeric NOT NULL CHECK (degrees BETWEEN -100 AND 100), good boolean NOT NULL, note text, user_id uuid,
    FOREIGN KEY (company_id, fridge_id) REFERENCES pharmacy.fridge (company_id, id)
);
-- What patients ask for on their page.
CREATE TABLE pharmacy.request (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, patient_id uuid NOT NULL, prescription_id uuid, text text, state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'DONE')), answer text, fill_id uuid, UNIQUE (company_id, id),
    FOREIGN KEY (company_id, patient_id) REFERENCES pharmacy.patient (company_id, id), FOREIGN KEY (company_id, prescription_id) REFERENCES pharmacy.prescription (company_id, id), FOREIGN KEY (company_id, fill_id) REFERENCES pharmacy.fill (company_id, id)
);
CREATE TABLE pharmacy.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, patient_id uuid NOT NULL, key uuid NOT NULL DEFAULT gen_random_uuid(), seen_at timestamptz, UNIQUE (company_id, key), UNIQUE (company_id, patient_id), FOREIGN KEY (company_id, patient_id) REFERENCES pharmacy.patient (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['substance', 'interaction', 'medicine', 'plan', 'patient', 'prescriber', 'prescription', 'claim', 'fill', 'fridge', 'request'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'pharmacy.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'pharmacy' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'pharmacy.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'pharmacy' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON pharmacy.%I (company_id, parent_id, position)', t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'pharmacy' AND column_name = 'patient_id' AND table_name <> 'page_key' LOOP
        EXECUTE format('CREATE INDEX ON pharmacy.%I (company_id, patient_id)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX substance_once ON pharmacy.substance (company_id, lower(name)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX interaction_once ON pharmacy.interaction (company_id, least(first_id, second_id), greatest(first_id, second_id)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX medicine_once ON pharmacy.medicine (company_id, item_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX patient_once ON pharmacy.patient (company_id, contact_id) WHERE archived_at IS NULL;
CREATE INDEX ON pharmacy.medicine_substance (company_id, substance_id);
CREATE INDEX ON pharmacy.fill (company_id, prescription_id);
CREATE INDEX ON pharmacy.fill (company_id, state);
CREATE INDEX ON pharmacy.fill (company_id, plan_id, claim_id);
CREATE INDEX ON pharmacy.fill_line (company_id, rx_line_id);
CREATE INDEX ON pharmacy.fill_line (company_id, medicine_id);
CREATE INDEX ON pharmacy.taken (company_id, fill_id);
CREATE INDEX ON pharmacy.reading (company_id, fridge_id, at DESC);
CREATE INDEX ON pharmacy.prescription (company_id, next_on) WHERE state = 'OPEN';
