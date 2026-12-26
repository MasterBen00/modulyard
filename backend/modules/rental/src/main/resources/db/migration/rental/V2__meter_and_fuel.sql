-- Kilometres, miles or machine hours, and fuel. The prices go into the terms of a contract like all others.
ALTER TABLE rental.item
    ADD COLUMN meter       text CHECK (meter IN ('KM', 'MILE', 'HOUR')),
    ADD COLUMN meter_free  integer CHECK (meter_free >= 0),
    ADD COLUMN meter_price numeric CHECK (meter_price >= 0),
    ADD COLUMN fuel_price  numeric CHECK (fuel_price >= 0),
    ADD CHECK ((meter IS NULL) = (meter_price IS NULL)),
    ADD CHECK (kind = 'UNIT' OR num_nonnulls(meter, fuel_price) = 0);

-- What the unit showed when it left and when it came back. A swap makes a second row.
CREATE TABLE rental.reading (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    hire_id    uuid NOT NULL REFERENCES rental.hire ON DELETE CASCADE,
    unit_id    uuid NOT NULL,
    out_meter  integer CHECK (out_meter >= 0),
    out_fuel   integer CHECK (out_fuel BETWEEN 0 AND 8),
    back_meter integer,
    back_fuel  integer CHECK (back_fuel BETWEEN 0 AND 8),
    back_at    timestamptz,
    CHECK (back_meter >= out_meter),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
CREATE INDEX ON rental.reading (company_id, unit_id);
CREATE INDEX ON rental.reading (hire_id);
CALL platform.protect_company_table('rental.reading');

ALTER TABLE rental.charge DROP CONSTRAINT charge_kind_check;
ALTER TABLE rental.charge ADD CONSTRAINT charge_kind_check CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'METER', 'FUEL', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER'));
