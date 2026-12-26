-- Large work that comes back after many years, such as a roof or a lift, to save for it in time.
CREATE TABLE property.big_work (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    every integer CHECK (every BETWEEN 1 AND 100),
    cost numeric NOT NULL CHECK (cost >= 0),
    last_year integer CHECK (last_year BETWEEN 1900 AND 2200),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id)
);
CALL platform.make_record_table('property.big_work');
CALL platform.protect_company_table('property.big_work');
CREATE INDEX ON property.big_work (company_id, property_id);
