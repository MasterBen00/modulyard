-- Parcels, vehicle passes, found things, halls to book and work that comes back.
CREATE TABLE property.parcel (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    unit_id uuid NOT NULL,
    addressee text,
    pieces integer NOT NULL DEFAULT 1 CHECK (pieces BETWEEN 1 AND 1000),
    place text,
    state text NOT NULL DEFAULT 'KEPT' CHECK (state IN ('KEPT', 'GIVEN', 'BACK')),
    came_at timestamptz NOT NULL,
    taken_by text,
    gone_at timestamptz,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    CHECK (state <> 'GIVEN' OR btrim(taken_by) <> '')
);
CREATE TABLE property.vehicle_pass (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    plate text GENERATED ALWAYS AS (upper(regexp_replace(name, '[^[:alnum:]]', '', 'g'))) STORED,
    unit_id uuid NOT NULL,
    contact_id uuid,
    kind text NOT NULL DEFAULT 'CAR' CHECK (kind IN ('CAR', 'MOTORCYCLE', 'BICYCLE', 'OTHER')),
    about text,
    space text,
    starts_on date NOT NULL,
    ends_on date,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    CHECK (ends_on >= starts_on)
);
CREATE TABLE property.found_thing (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    property_id uuid NOT NULL,
    found_on date NOT NULL,
    found_at text,
    place text,
    state text NOT NULL DEFAULT 'KEPT' CHECK (state IN ('KEPT', 'RETURNED', 'AWAY')),
    taken_by text,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    CHECK (state <> 'RETURNED' OR btrim(taken_by) <> '')
);
CREATE TABLE property.hall (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    property_id uuid NOT NULL,
    opens text NOT NULL DEFAULT '08:00',
    closes text NOT NULL DEFAULT '22:00',
    people integer CHECK (people >= 1),
    price numeric CHECK (price >= 0),
    per text NOT NULL DEFAULT 'BOOKING' CHECK (per IN ('BOOKING', 'HOUR')),
    tax_group_id uuid,
    about text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE property.hall_booking (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL,
    hall_id uuid NOT NULL,
    unit_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    date date NOT NULL,
    starts text NOT NULL,
    ends text NOT NULL,
    people integer CHECK (people >= 1),
    price numeric NOT NULL DEFAULT 0 CHECK (price >= 0),
    state text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'BOOKED', 'CANCELLED')),
    charged boolean NOT NULL DEFAULT false,
    charge_id uuid,
    CHECK (charged = (charge_id IS NOT NULL)),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, hall_id) REFERENCES property.hall (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, charge_id) REFERENCES property.charge (company_id, id),
    CHECK (starts ~ '^[0-2][0-9]:[0-5][0-9]$' AND ends ~ '^[0-2][0-9]:[0-5][0-9]$' AND ends > starts),
    CONSTRAINT one_party_in_a_hall EXCLUDE USING gist (company_id WITH =, hall_id WITH =, date WITH =, int4range(left(starts, 2)::integer * 60 + right(starts, 2)::integer, left(ends, 2)::integer * 60 + right(ends, 2)::integer) WITH &&) WHERE (state = 'BOOKED')
);
CREATE TABLE property.duty (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    property_id uuid NOT NULL,
    kind text NOT NULL DEFAULT 'OTHER' CHECK (kind IN ('LIFT', 'GENERATOR', 'WATER', 'FIRE', 'CLEANING', 'GUARD', 'GARDEN', 'OTHER')),
    every integer NOT NULL DEFAULT 1 CHECK (every BETWEEN 1 AND 1000),
    unit text NOT NULL DEFAULT 'MONTH' CHECK (unit IN ('DAY', 'WEEK', 'MONTH')),
    next_on date NOT NULL,
    last_on date,
    member_id uuid REFERENCES platform.app_user,
    contact_id uuid,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['parcel', 'vehicle_pass', 'found_thing', 'hall', 'hall_booking', 'duty'] LOOP
        CALL platform.make_record_table(('property.' || name)::regclass);
        CALL platform.protect_company_table(('property.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON property.parcel (company_id, state, came_at);
CREATE INDEX ON property.vehicle_pass (company_id, plate);
CREATE INDEX ON property.hall_booking (company_id, date);
CREATE INDEX ON property.duty (company_id, next_on);
