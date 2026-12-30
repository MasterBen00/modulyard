ALTER TABLE manufacturing.production_order ADD COLUMN scheduled_on date;

CREATE TABLE manufacturing.maintenance_window (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    centre_id uuid NOT NULL,
    starts_on date NOT NULL,
    ends_on date NOT NULL CHECK (ends_on >= starts_on),
    hours_per_day numeric CHECK (hours_per_day > 0 AND hours_per_day <= 24),
    reference text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id)
);
CALL platform.make_record_table('manufacturing.maintenance_window');
CALL platform.protect_company_table('manufacturing.maintenance_window');
CREATE INDEX ON manufacturing.maintenance_window (company_id, centre_id, starts_on, ends_on) WHERE archived_at IS NULL;
