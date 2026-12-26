-- While this says why, nobody may hand the asset over or drive it.
ALTER TABLE assets.asset ADD COLUMN stopped_because text;
CREATE TABLE assets.vehicle (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    plate      text NOT NULL CHECK (btrim(plate) <> ''),
    asset_id   uuid,
    fuel       text CHECK (fuel IN ('PETROL', 'DIESEL', 'GAS', 'ELECTRIC', 'OTHER')),
    driver_id  uuid REFERENCES platform.app_user,
    -- The last day the driver's licence counts. Its number is not kept.
    licence_until date,
    first_km   numeric NOT NULL DEFAULT 0 CHECK (first_km >= 0),
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, plate),
    UNIQUE (company_id, asset_id),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);
CREATE TABLE assets.vehicle_paper (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('REGISTRATION', 'FITNESS', 'TAX', 'INSURANCE', 'ROUTE', 'OTHER')),
    until_on   date    NOT NULL,
    remind_days integer NOT NULL DEFAULT 30 CHECK (remind_days BETWEEN 0 AND 365),
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.vehicle (company_id, id)
);
CREATE TABLE assets.trip (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    vehicle_id uuid    NOT NULL,
    driver_id  uuid    NOT NULL REFERENCES platform.app_user,
    date       date    NOT NULL,
    from_km    numeric NOT NULL CHECK (from_km >= 0),
    to_km      numeric NOT NULL CHECK (to_km >= from_km),
    private    boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES assets.vehicle (company_id, id)
);
CREATE TABLE assets.fuel (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    vehicle_id uuid    NOT NULL,
    date       date    NOT NULL,
    km         numeric NOT NULL CHECK (km >= 0),
    amount     numeric NOT NULL CHECK (amount > 0),
    cost       numeric NOT NULL DEFAULT 0 CHECK (cost >= 0),
    full_tank  boolean NOT NULL DEFAULT true,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES assets.vehicle (company_id, id)
);
CREATE TABLE assets.incident (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    kind       text    NOT NULL CHECK (kind IN ('FINE', 'ACCIDENT', 'THEFT')),
    vehicle_id uuid    NOT NULL,
    driver_id  uuid    REFERENCES platform.app_user,
    date       date    NOT NULL,
    cost       numeric NOT NULL DEFAULT 0 CHECK (cost >= 0),
    paid_by    text    CHECK (paid_by IN ('COMPANY', 'DRIVER', 'INSURANCE', 'OTHER')),
    pay_until  date,
    state      text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    about      text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES assets.vehicle (company_id, id)
);
CREATE INDEX ON assets.trip (company_id, vehicle_id, date);
CREATE INDEX ON assets.fuel (company_id, vehicle_id, date);
CREATE INDEX ON assets.incident (company_id, vehicle_id);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['vehicle', 'trip', 'fuel', 'incident'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'assets.' || name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['vehicle', 'vehicle_paper', 'trip', 'fuel', 'incident'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'assets.' || name);
    END LOOP;
END $$;
