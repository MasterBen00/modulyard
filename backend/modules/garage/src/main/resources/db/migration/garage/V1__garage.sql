CALL platform.open_module_schema('garage');

CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;

CREATE TABLE garage.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, page_open boolean NOT NULL DEFAULT false, note text, opens time NOT NULL DEFAULT '08:00', closes time NOT NULL DEFAULT '17:00' CHECK (closes > opens), days int[] NOT NULL DEFAULT '{1,2,3,4,5}', closed date[] NOT NULL DEFAULT '{}',
    lead_hours int NOT NULL DEFAULT 24 CHECK (lead_hours BETWEEN 0 AND 720), ahead_days int NOT NULL DEFAULT 60 CHECK (ahead_days BETWEEN 1 AND 365), online_a_day int CHECK (online_a_day > 0), least_minutes int NOT NULL DEFAULT 60 CHECK (least_minutes BETWEEN 15 AND 480), offer_car boolean NOT NULL DEFAULT false,
    due_mail boolean NOT NULL DEFAULT false, due_days int NOT NULL DEFAULT 30 CHECK (due_days BETWEEN 1 AND 180), later_months int NOT NULL DEFAULT 3 CHECK (later_months BETWEEN 1 AND 36), tyre_red numeric NOT NULL DEFAULT 1.6 CHECK (tyre_red >= 0), tyre_amber numeric NOT NULL DEFAULT 3 CHECK (tyre_amber >= 0), car_terms text
);
CREATE TABLE garage.bay (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL DEFAULT 'LIFT' CHECK (kind IN ('LIFT', 'FLOOR', 'TYRES', 'ALIGN', 'TEST', 'PAINT', 'OUTSIDE')), online boolean NOT NULL DEFAULT true, out_of_use boolean NOT NULL DEFAULT false, place int NOT NULL DEFAULT 0, note text, UNIQUE (company_id, id)
);
-- A repair on a lift. The database keeps two cars off the same lift.
CREATE TABLE garage.slot (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, bay_id uuid NOT NULL, job_id uuid NOT NULL, starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK (ends_at > starts_at), person_id uuid, waits boolean NOT NULL DEFAULT false, note text, online boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, bay_id) REFERENCES garage.bay (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id) ON DELETE CASCADE,
    CONSTRAINT one_car_a_lift EXCLUDE USING gist (company_id WITH =, bay_id WITH =, tstzrange(starts_at, ends_at) WITH &&)
);
-- What a workshop knows about a car besides its plate and its owner.
CREATE TABLE garage.vehicle (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, device_id uuid NOT NULL, fuel text CHECK (fuel IN ('PETROL', 'DIESEL', 'HYBRID', 'PLUG_IN', 'ELECTRIC', 'GAS', 'OTHER')), gearbox text CHECK (gearbox IN ('MANUAL', 'AUTOMATIC')), engine text, power_kw int CHECK (power_kw > 0), registered_on date,
    oil text, oil_litres numeric CHECK (oil_litres > 0), coolant text, tyre_size text, pressure_front numeric CHECK (pressure_front > 0), pressure_rear numeric CHECK (pressure_rear > 0), wheel_torque int CHECK (wheel_torque > 0), wheel_lock text, note text, key uuid NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, id), UNIQUE (company_id, device_id), UNIQUE (company_id, key), FOREIGN KEY (company_id, device_id) REFERENCES repairs.device (company_id, id)
);
CREATE TABLE garage.vehicle_date (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    text text NOT NULL, on_date date, every_months int CHECK (every_months > 0), at_meter int CHECK (at_meter > 0), every_meter int CHECK (every_meter > 0), told_for date, UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES garage.vehicle (company_id, id) ON DELETE CASCADE
);
-- What is looked at, and from which value a colour changes.
CREATE TABLE garage.sheet (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), usual boolean NOT NULL DEFAULT false, UNIQUE (company_id, id)
);
CREATE TABLE garage.sheet_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    area text NOT NULL, text text NOT NULL, unit text, amber numeric, red numeric, fault_id uuid, UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES garage.sheet (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, fault_id) REFERENCES repairs.fault (company_id, id)
);
CREATE TABLE garage.check_up (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, job_id uuid NOT NULL, device_id uuid NOT NULL, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'SENT', 'ANSWERED')), person_id uuid, meter int CHECK (meter >= 0), text text, red int NOT NULL DEFAULT 0, amber int NOT NULL DEFAULT 0, offered numeric NOT NULL DEFAULT 0, sold numeric NOT NULL DEFAULT 0, sent_at timestamptz, answered_at timestamptz, answered_by text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id), FOREIGN KEY (company_id, device_id) REFERENCES repairs.device (company_id, id)
);
CREATE TABLE garage.check_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    area text NOT NULL, text text NOT NULL, unit text, amber numeric, red numeric, value numeric, colour text CHECK (colour IN ('GREEN', 'AMBER', 'RED', 'NONE')), note text, fault_id uuid, price numeric CHECK (price >= 0), answer text CHECK (answer IN ('YES', 'LATER', 'NO')),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES garage.check_up (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, fault_id) REFERENCES repairs.fault (company_id, id)
);
CREATE TABLE garage.check_photo (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, check_id uuid NOT NULL, line_id uuid NOT NULL, file_id uuid NOT NULL REFERENCES platform.stored_file ON DELETE CASCADE,
    UNIQUE (company_id, id), UNIQUE (company_id, file_id), FOREIGN KEY (company_id, check_id) REFERENCES garage.check_up (company_id, id) ON DELETE CASCADE
);
-- What was found and not done. It comes up again at the next visit.
CREATE TABLE garage.later (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), device_id uuid NOT NULL, colour text NOT NULL DEFAULT 'AMBER' CHECK (colour IN ('AMBER', 'RED')), state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'DROPPED')), found_on date NOT NULL, told text, remind_on date, reminded_on date, fault_id uuid, price numeric CHECK (price >= 0), check_id uuid, job_id uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, device_id) REFERENCES repairs.device (company_id, id), FOREIGN KEY (company_id, fault_id) REFERENCES repairs.fault (company_id, id), FOREIGN KEY (company_id, check_id) REFERENCES garage.check_up (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id)
);
CREATE TABLE garage.tyres (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, device_id uuid NOT NULL, season text NOT NULL DEFAULT 'WINTER' CHECK (season IN ('SUMMER', 'WINTER', 'ALL')), state text NOT NULL DEFAULT 'STORED' CHECK (state IN ('STORED', 'ON_CAR', 'GONE')), place text, size text, brand text, made text, rims text NOT NULL DEFAULT 'STEEL' CHECK (rims IN ('NONE', 'STEEL', 'ALLOY')), pieces int NOT NULL DEFAULT 4 CHECK (pieces BETWEEN 1 AND 12),
    front_left numeric CHECK (front_left >= 0), front_right numeric CHECK (front_right >= 0), rear_left numeric CHECK (rear_left >= 0), rear_right numeric CHECK (rear_right >= 0), measured_on date, stored_on date, price numeric CHECK (price >= 0), asked_on date, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, device_id) REFERENCES repairs.device (company_id, id)
);
CREATE TABLE garage.courtesy (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), plate text NOT NULL, fuel text, gearbox text CHECK (gearbox IN ('MANUAL', 'AUTOMATIC')), meter int NOT NULL DEFAULT 0 CHECK (meter >= 0), fuel_now int NOT NULL DEFAULT 8 CHECK (fuel_now BETWEEN 0 AND 8), test_on date, insured_until date, out_of_use boolean NOT NULL DEFAULT false,
    day_price numeric NOT NULL DEFAULT 0 CHECK (day_price >= 0), free_distance int CHECK (free_distance >= 0), distance_price numeric NOT NULL DEFAULT 0 CHECK (distance_price >= 0), fuel_price numeric NOT NULL DEFAULT 0 CHECK (fuel_price >= 0), item_id uuid, damage text, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE garage.drive (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, courtesy_id uuid NOT NULL, contact_id uuid NOT NULL, job_id uuid, state text NOT NULL DEFAULT 'BOOKED' CHECK (state IN ('BOOKED', 'OUT', 'BACK', 'CANCELLED')), from_at timestamptz NOT NULL, until_at timestamptz NOT NULL CHECK (until_at > from_at), out_at timestamptz, back_at timestamptz,
    driver text, licence text, licence_until date, meter_out int CHECK (meter_out >= 0), meter_in int CHECK (meter_in >= meter_out), fuel_out int CHECK (fuel_out BETWEEN 0 AND 8), fuel_in int CHECK (fuel_in BETWEEN 0 AND 8), damage_out text, damage_in text, signature uuid, total numeric NOT NULL DEFAULT 0, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, courtesy_id) REFERENCES garage.courtesy (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, job_id) REFERENCES repairs.job (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['bay', 'vehicle', 'sheet', 'check_up', 'later', 'tyres', 'courtesy', 'drive'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'garage.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'garage' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'garage.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'garage' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON garage.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
ALTER TABLE garage.drive ADD CONSTRAINT one_driver_a_car EXCLUDE USING gist (company_id WITH =, courtesy_id WITH =, tstzrange(from_at, until_at) WITH &&) WHERE (state IN ('BOOKED', 'OUT') AND archived_at IS NULL);
CREATE UNIQUE INDEX one_out_a_car ON garage.drive (company_id, courtesy_id) WHERE state = 'OUT';
CREATE UNIQUE INDEX one_set_a_place ON garage.tyres (company_id, lower(place)) WHERE state = 'STORED' AND place IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX one_set_on_a_car ON garage.tyres (company_id, device_id) WHERE state = 'ON_CAR' AND archived_at IS NULL;
CREATE UNIQUE INDEX one_usual_sheet ON garage.sheet (company_id) WHERE usual AND archived_at IS NULL;
CREATE INDEX ON garage.slot (company_id, starts_at);
CREATE INDEX ON garage.slot (company_id, job_id);
CREATE INDEX ON garage.vehicle_date (company_id, on_date);
CREATE INDEX ON garage.check_up (company_id, job_id);
CREATE INDEX ON garage.check_up (company_id, device_id);
CREATE INDEX ON garage.check_photo (company_id, check_id);
CREATE INDEX ON garage.later (company_id, device_id) WHERE state = 'OPEN';
CREATE INDEX ON garage.tyres (company_id, device_id);
CREATE INDEX ON garage.drive (company_id, job_id);
CREATE INDEX ON garage.drive (company_id, contact_id);
