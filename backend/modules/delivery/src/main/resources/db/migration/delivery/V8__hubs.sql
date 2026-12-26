-- Places where parcels are sorted, the bags they travel in, and the trips between those places.
CREATE TABLE delivery.hub (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    code       text,
    address    text,
    phone      text,
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE delivery.hub_way (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    to_id      uuid    NOT NULL,
    via_id     uuid    NOT NULL,
    CHECK (to_id <> parent_id AND via_id <> parent_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.hub (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, to_id) REFERENCES delivery.hub (company_id, id),
    FOREIGN KEY (company_id, via_id) REFERENCES delivery.hub (company_id, id)
);
CREATE INDEX ON delivery.hub_way (parent_id);
CREATE TABLE delivery.hub_trip (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    from_id    uuid NOT NULL,
    to_id      uuid NOT NULL CHECK (to_id <> from_id),
    date       date NOT NULL,
    state      text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'ON_WAY', 'ARRIVED')),
    vehicle_id uuid,
    carrier    text,
    left_at    timestamptz,
    arrived_at timestamptz,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, from_id) REFERENCES delivery.hub (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES delivery.hub (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES delivery.vehicle (company_id, id)
);
CREATE TABLE delivery.bag (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    from_id    uuid NOT NULL,
    to_id      uuid NOT NULL CHECK (to_id <> from_id),
    trip_id    uuid,
    state      text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED', 'ON_WAY', 'HERE', 'EMPTY', 'LOST')),
    seal       text,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (state <> 'ON_WAY' OR trip_id IS NOT NULL),
    FOREIGN KEY (company_id, from_id) REFERENCES delivery.hub (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES delivery.hub (company_id, id),
    FOREIGN KEY (company_id, trip_id) REFERENCES delivery.hub_trip (company_id, id)
);
CREATE INDEX ON delivery.bag (company_id, from_id, state);
CREATE INDEX ON delivery.bag (company_id, to_id, state);
CREATE INDEX ON delivery.bag (trip_id);
ALTER TABLE delivery.area ADD COLUMN hub_id uuid, ADD FOREIGN KEY (company_id, hub_id) REFERENCES delivery.hub (company_id, id);
ALTER TABLE delivery.driver ADD COLUMN hub_id uuid, ADD FOREIGN KEY (company_id, hub_id) REFERENCES delivery.hub (company_id, id);

ALTER TABLE delivery.parcel DROP CONSTRAINT parcel_place_check;
ALTER TABLE delivery.parcel ADD CONSTRAINT parcel_place_check CHECK (place IN ('DEPOT', 'DRIVER', 'COURIER', 'CUSTOMER', 'MOVING', 'LOST'));
-- The hub is where it lies, or the last one it was seen at while it moves or is lost. Empty means the depot, before any scan.
ALTER TABLE delivery.parcel ADD COLUMN hub_id uuid, ADD COLUMN bag_id uuid, ADD COLUMN since timestamptz NOT NULL DEFAULT now(),
    ADD FOREIGN KEY (company_id, hub_id) REFERENCES delivery.hub (company_id, id),
    ADD FOREIGN KEY (company_id, bag_id) REFERENCES delivery.bag (company_id, id),
    ADD CONSTRAINT bag_only_between_hubs CHECK (bag_id IS NULL OR place IN ('DEPOT', 'MOVING')),
    ADD CONSTRAINT moving_in_a_bag CHECK (place <> 'MOVING' OR bag_id IS NOT NULL);
CREATE INDEX ON delivery.parcel (bag_id) WHERE bag_id IS NOT NULL;
CREATE INDEX ON delivery.parcel (company_id, hub_id) WHERE hub_id IS NOT NULL;

-- Whoever moves a parcel need not think of the hub: with a driver or customer it is at none, and it comes back to the driver's own hub.
CREATE FUNCTION delivery.parcel_moved() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.place IN ('DRIVER', 'COURIER', 'CUSTOMER') THEN
        NEW.hub_id := NULL;
        NEW.bag_id := NULL;
    ELSIF NEW.place = 'LOST' THEN
        NEW.bag_id := NULL;
    ELSIF OLD.place = 'DRIVER' AND NEW.place = 'DEPOT' AND NEW.hub_id IS NULL THEN
        NEW.hub_id := (SELECT d.hub_id FROM delivery.driver d WHERE d.id = OLD.driver_id);
    END IF;
    IF NEW.place <> OLD.place OR NEW.hub_id IS DISTINCT FROM OLD.hub_id THEN NEW.since := now(); END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER parcel_moved BEFORE UPDATE ON delivery.parcel FOR EACH ROW EXECUTE FUNCTION delivery.parcel_moved();

CALL platform.make_record_table('delivery.hub');
CALL platform.make_record_table('delivery.hub_trip');
CALL platform.make_record_table('delivery.bag');
CALL platform.protect_company_table('delivery.hub');
CALL platform.protect_company_table('delivery.hub_way');
CALL platform.protect_company_table('delivery.hub_trip');
CALL platform.protect_company_table('delivery.bag');
