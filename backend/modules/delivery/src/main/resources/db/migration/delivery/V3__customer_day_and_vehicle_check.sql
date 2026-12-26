-- The customer may choose another day behind their link, and say where the parcel can be left.
ALTER TABLE delivery.settings ADD COLUMN pick_day boolean NOT NULL DEFAULT false;
-- What a driver looks at before the route starts. Empty means no check.
ALTER TABLE delivery.settings ADD COLUMN check_points text[] NOT NULL DEFAULT '{}';
ALTER TABLE delivery.job ADD COLUMN customer_note text CHECK (length(customer_note) <= 500);

CREATE TABLE delivery.vehicle_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    vehicle_id uuid        NOT NULL,
    driver_id  uuid        NOT NULL,
    route_id   uuid        NOT NULL,
    checked_at timestamptz NOT NULL,
    state      text        NOT NULL CHECK (state IN ('GOOD', 'PROBLEM', 'SOLVED')),
    points     text        NOT NULL,
    problems   text,
    solved     text,
    UNIQUE (company_id, id),
    CHECK ((state = 'GOOD') = (problems IS NULL)),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES delivery.vehicle (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id)
);
CALL platform.make_record_table('delivery.vehicle_check');
CALL platform.protect_company_table('delivery.vehicle_check');
CREATE INDEX ON delivery.vehicle_check (company_id, vehicle_id, checked_at);
CREATE INDEX ON delivery.vehicle_check (company_id, route_id);
