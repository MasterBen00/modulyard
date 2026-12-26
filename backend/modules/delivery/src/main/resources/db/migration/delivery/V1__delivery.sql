CALL platform.open_module_schema('delivery');

CREATE TABLE delivery.settings (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL UNIQUE REFERENCES platform.company,
    depot_name    text    NOT NULL CHECK (btrim(depot_name) <> ''),
    depot_address text,
    depot_lat     numeric(9, 6) CHECK (depot_lat BETWEEN -90 AND 90),
    depot_lng     numeric(9, 6) CHECK (depot_lng BETWEEN -180 AND 180),
    start_time    text    NOT NULL CHECK (start_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    speed         integer NOT NULL CHECK (speed BETWEEN 3 AND 130),
    stop_minutes  integer NOT NULL CHECK (stop_minutes BETWEEN 0 AND 240),
    proof         text    NOT NULL CHECK (proof IN ('NONE', 'ANY', 'PHOTO', 'SIGNATURE', 'CODE', 'BARCODE')),
    most_tries    integer NOT NULL CHECK (most_tries BETWEEN 1 AND 20),
    location_days integer NOT NULL CHECK (location_days BETWEEN 1 AND 90),
    track_days    integer NOT NULL CHECK (track_days BETWEEN 1 AND 365),
    tell_planned  boolean NOT NULL,
    tell_on_way   boolean NOT NULL,
    tell_result   boolean NOT NULL,
    sms           boolean NOT NULL,
    auto_jobs     boolean NOT NULL,
    note          text,
    CHECK ((depot_lat IS NULL) = (depot_lng IS NULL))
);

CREATE TABLE delivery.area (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    name           text NOT NULL CHECK (btrim(name) <> ''),
    places         text[],
    lat            numeric(9, 6) CHECK (lat BETWEEN -90 AND 90),
    lng            numeric(9, 6) CHECK (lng BETWEEN -180 AND 180),
    free_from      numeric CHECK (free_from >= 0),
    daily_capacity integer CHECK (daily_capacity >= 0),
    note           text,
    UNIQUE (company_id, id),
    CHECK ((lat IS NULL) = (lng IS NULL))
);
-- The first line that is heavy enough counts. A line without a weight is for everything heavier.
CREATE TABLE delivery.area_charge (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    up_to_kg   numeric CHECK (up_to_kg > 0),
    charge     numeric NOT NULL CHECK (charge >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.area (company_id, id) ON DELETE CASCADE
);
CREATE TABLE delivery.area_window (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    weekday    text    CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    starts     text    NOT NULL CHECK (starts ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    ends       text    NOT NULL CHECK (ends ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    capacity   integer CHECK (capacity >= 0),
    CHECK (ends COLLATE "C" > starts COLLATE "C"),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.area (company_id, id) ON DELETE CASCADE
);
CREATE TABLE delivery.vehicle (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    plate        text,
    most_kg      numeric CHECK (most_kg > 0),
    most_parcels integer CHECK (most_parcels > 0),
    cost_per_km  numeric CHECK (cost_per_km >= 0),
    note         text,
    UNIQUE (company_id, id)
);
CREATE TABLE delivery.driver (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    name           text NOT NULL CHECK (btrim(name) <> ''),
    user_id        uuid REFERENCES platform.app_user,
    phone          text,
    vehicle_id     uuid,
    -- Only the driver changes this, on their own phone.
    share_location boolean NOT NULL DEFAULT false,
    note           text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES delivery.vehicle (company_id, id)
);
CREATE TABLE delivery.driver_hours (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    weekday    text    NOT NULL CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    starts     text    NOT NULL CHECK (starts ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    ends       text    NOT NULL CHECK (ends ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    CHECK (ends COLLATE "C" > starts COLLATE "C"),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.driver (company_id, id) ON DELETE CASCADE
);
CREATE TABLE delivery.driver_off (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    from_date  date    NOT NULL,
    to_date    date    NOT NULL,
    why        text,
    CHECK (to_date >= from_date),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.driver (company_id, id) ON DELETE CASCADE
);
CREATE TABLE delivery.reason (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    advice     text NOT NULL DEFAULT 'RETRY' CHECK (advice IN ('RETRY', 'RETURN')),
    UNIQUE (company_id, id)
);

CREATE TABLE delivery.route (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    date         date    NOT NULL,
    driver_id    uuid    NOT NULL,
    vehicle_id   uuid,
    state        text    NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'RUNNING', 'DONE', 'CANCELLED')),
    start_time   text    NOT NULL CHECK (start_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    accepted_at  timestamptz,
    started_at   timestamptz,
    ended_at     timestamptz,
    -- Straight lines between the stops, fixed when the route starts.
    planned_km   numeric CHECK (planned_km >= 0),
    -- From the driver's phone, worked out at the end so the places themselves can be removed.
    phone_km     numeric CHECK (phone_km >= 0),
    meter_km     numeric CHECK (meter_km >= 0),
    other_cost   numeric CHECK (other_cost >= 0),
    note         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (state NOT IN ('RUNNING', 'DONE') OR started_at IS NOT NULL),
    CHECK (ended_at >= started_at),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id),
    FOREIGN KEY (company_id, vehicle_id) REFERENCES delivery.vehicle (company_id, id)
);
CREATE UNIQUE INDEX one_running_route ON delivery.route (company_id, driver_id) WHERE state = 'RUNNING';

CREATE TABLE delivery.job (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL,
    kind           text    NOT NULL DEFAULT 'DELIVER' CHECK (kind IN ('DELIVER', 'COLLECT', 'TRANSFER')),
    state          text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'PLANNED', 'OUT', 'DONE', 'FAILED', 'RETURNED', 'CANCELLED')),
    contact_id     uuid,
    recipient      text    NOT NULL,
    phone          text,
    email          text,
    address        text    NOT NULL,
    area_id        uuid,
    lat            numeric(9, 6) CHECK (lat BETWEEN -90 AND 90),
    lng            numeric(9, 6) CHECK (lng BETWEEN -180 AND 180),
    date           date    NOT NULL,
    window_from    text    CHECK (window_from ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    window_to      text    CHECK (window_to ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    parcels        integer NOT NULL DEFAULT 1 CHECK (parcels BETWEEN 1 AND 200),
    weight         numeric CHECK (weight >= 0),
    goods          text,
    goods_value    numeric CHECK (goods_value >= 0),
    charge         numeric CHECK (charge >= 0),
    cash_due       numeric NOT NULL DEFAULT 0 CHECK (cash_due >= 0),
    cash_collected numeric NOT NULL DEFAULT 0 CHECK (cash_collected >= 0),
    proof          text    NOT NULL CHECK (proof IN ('NONE', 'ANY', 'PHOTO', 'SIGNATURE', 'CODE', 'BARCODE')),
    door_code      text    NOT NULL DEFAULT lpad(floor(random() * 10000)::int::text, 4, '0') CHECK (door_code ~ '^[0-9]{4}$'),
    instructions   text,
    note           text,
    source_type    text,
    source_id      uuid,
    source_number  text,
    driver_id      uuid,
    route_id       uuid,
    tries          integer NOT NULL DEFAULT 0,
    done_at        timestamptz,
    late_minutes   integer CHECK (late_minutes >= 0),
    received_by    text,
    failed_because text,
    track_code     text    UNIQUE,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((lat IS NULL) = (lng IS NULL)),
    CHECK (window_to COLLATE "C" > window_from COLLATE "C"),
    CHECK ((state = 'DONE') = (done_at IS NOT NULL)),
    CHECK ((source_type IS NULL) = (source_id IS NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES delivery.area (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id)
);

CREATE TABLE delivery.stop (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    route_id        uuid    NOT NULL,
    job_id          uuid    NOT NULL,
    position        integer NOT NULL,
    state           text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'ARRIVED', 'DONE', 'FAILED', 'REMOVED')),
    -- When the driver should have arrived, as planned when the route started or the stop was added.
    planned_at      timestamptz,
    added_late      boolean NOT NULL DEFAULT false,
    arrived_at      timestamptz,
    finished_at     timestamptz,
    UNIQUE (company_id, id),
    CHECK ((state IN ('DONE', 'FAILED')) = (finished_at IS NOT NULL)),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id)
);
-- A job is on one route at a time.
CREATE UNIQUE INDEX one_open_stop ON delivery.stop (company_id, job_id) WHERE state IN ('OPEN', 'ARRIVED');

-- One row for each parcel, so it is with one driver or in one place, never two.
CREATE TABLE delivery.parcel (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    job_id     uuid    NOT NULL,
    position   integer NOT NULL,
    code       text    NOT NULL,
    place      text    NOT NULL CHECK (place IN ('DEPOT', 'DRIVER', 'CUSTOMER')),
    driver_id  uuid,
    UNIQUE (company_id, code),
    UNIQUE (company_id, job_id, position),
    CONSTRAINT one_place CHECK ((place = 'DRIVER') = (driver_id IS NOT NULL)),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id)
);
CREATE TABLE delivery.attempt (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    job_id      uuid        NOT NULL,
    stop_id     uuid        NOT NULL,
    route_id    uuid        NOT NULL,
    driver_id   uuid        NOT NULL,
    result      text        NOT NULL CHECK (result IN ('DONE', 'FAILED')),
    reason_id   uuid,
    note        text,
    received_by text,
    at          timestamptz NOT NULL,
    saved_at    timestamptz NOT NULL DEFAULT now(),
    lat         numeric(9, 6),
    lng         numeric(9, 6),
    user_id     uuid        REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, stop_id),
    CHECK ((result = 'FAILED') = (reason_id IS NOT NULL)),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, stop_id) REFERENCES delivery.stop (company_id, id),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES delivery.reason (company_id, id)
);
CREATE UNIQUE INDEX delivered_once ON delivery.attempt (company_id, job_id) WHERE result = 'DONE';
CREATE TABLE delivery.proof (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    job_id       uuid    NOT NULL,
    attempt_id   uuid    NOT NULL,
    kind         text    NOT NULL CHECK (kind IN ('PHOTO', 'SIGNATURE', 'CODE', 'BARCODE')),
    -- Pictures are in the file store. The others only say that the code was right.
    content_type text,
    size         integer,
    CHECK ((kind IN ('PHOTO', 'SIGNATURE')) = (content_type IS NOT NULL)),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, attempt_id) REFERENCES delivery.attempt (company_id, id)
);
-- What happened to a job, with the time on the phone. Shown to staff, and partly to the customer.
CREATE TABLE delivery.event (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    job_id      uuid        NOT NULL,
    route_id    uuid,
    kind        text        NOT NULL,
    text        text        NOT NULL,
    at          timestamptz NOT NULL,
    saved_at    timestamptz NOT NULL DEFAULT now(),
    user_id     uuid        REFERENCES platform.app_user,
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id)
);

CREATE TABLE delivery.handover (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    driver_id   uuid    NOT NULL,
    date        date    NOT NULL,
    state       text    NOT NULL DEFAULT 'DONE' CHECK (state IN ('DONE', 'CANCELLED')),
    held_before numeric NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    still_held  numeric NOT NULL CHECK (still_held >= 0),
    note        text,
    request_key uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    UNIQUE (company_id, request_key),
    CHECK (held_before = amount + still_held),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id)
);
-- Never changed or removed. A mistake gets another line with the opposite sign.
CREATE TABLE delivery.cash_entry (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    driver_id   uuid        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('COLLECTED', 'HANDED_OVER')),
    amount      numeric     NOT NULL CHECK (amount <> 0),
    job_id      uuid,
    handover_id uuid,
    why         text,
    at          timestamptz NOT NULL,
    saved_at    timestamptz NOT NULL DEFAULT now(),
    user_id     uuid        REFERENCES platform.app_user,
    CHECK ((kind = 'COLLECTED') = (job_id IS NOT NULL)),
    CHECK ((kind = 'HANDED_OVER') = (handover_id IS NOT NULL)),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, handover_id) REFERENCES delivery.handover (company_id, id)
);

-- Where a driver was during a route. Removed after some days, see the settings.
CREATE TABLE delivery.location (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid          NOT NULL REFERENCES platform.company,
    route_id   uuid          NOT NULL,
    driver_id  uuid          NOT NULL,
    at         timestamptz   NOT NULL,
    lat        numeric(9, 6) NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng        numeric(9, 6) NOT NULL CHECK (lng BETWEEN -180 AND 180),
    accuracy   integer,
    UNIQUE (company_id, route_id, at),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id)
);
-- Everything a phone sent, by the number the phone gave it, so sending it again changes nothing.
CREATE TABLE delivery.phone_action (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    key        uuid        NOT NULL,
    driver_id  uuid        NOT NULL,
    kind       text        NOT NULL,
    phone_at   text,
    saved_at   timestamptz NOT NULL DEFAULT now(),
    answer     text,
    UNIQUE (company_id, key),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['area', 'vehicle', 'driver', 'reason', 'route', 'job', 'handover'] LOOP
        CALL platform.make_record_table(('delivery.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'delivery' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('delivery.' || name)::regclass);
    END LOOP;
END $$;
REVOKE UPDATE, DELETE ON delivery.cash_entry, delivery.attempt, delivery.proof, delivery.event FROM modulyard_app;
-- The place of the driver at the door is removed after some days, like all others.
GRANT UPDATE (lat, lng) ON delivery.attempt TO modulyard_app;
REVOKE DELETE ON delivery.stop FROM modulyard_app;

-- An order or stock delivery has one job at a time, even after two clicks at once.
CREATE UNIQUE INDEX one_job_for_source ON delivery.job (company_id, source_type, source_id) WHERE state NOT IN ('CANCELLED', 'RETURNED') AND archived_at IS NULL;
-- A person who signs in is one driver.
CREATE UNIQUE INDEX one_driver_for_person ON delivery.driver (company_id, user_id) WHERE archived_at IS NULL;
CREATE INDEX ON delivery.area_charge (company_id, parent_id);
CREATE INDEX ON delivery.area_window (company_id, parent_id);
CREATE INDEX ON delivery.driver_hours (company_id, parent_id);
CREATE INDEX ON delivery.driver_off (company_id, parent_id);
CREATE INDEX ON delivery.route (company_id, date);
CREATE INDEX ON delivery.route (company_id, driver_id, date);
CREATE INDEX ON delivery.job (company_id, date);
CREATE INDEX ON delivery.job (company_id, state, date);
CREATE INDEX ON delivery.job (company_id, area_id, date);
CREATE INDEX ON delivery.job (company_id, contact_id);
-- To find the place on the map that an earlier job to the same address had.
CREATE INDEX ON delivery.job (company_id, md5(lower(address))) WHERE lat IS NOT NULL;
CREATE INDEX ON delivery.job (company_id, route_id) WHERE route_id IS NOT NULL;
CREATE INDEX ON delivery.job (company_id, source_type, source_id) WHERE source_id IS NOT NULL;
CREATE INDEX ON delivery.stop (company_id, route_id, position);
CREATE INDEX ON delivery.stop (company_id, job_id);
CREATE INDEX ON delivery.parcel (company_id, driver_id) WHERE driver_id IS NOT NULL;
CREATE INDEX ON delivery.attempt (company_id, job_id);
CREATE INDEX ON delivery.attempt (company_id, at);
CREATE INDEX ON delivery.proof (company_id, job_id);
CREATE INDEX ON delivery.event (company_id, job_id, at);
CREATE INDEX ON delivery.cash_entry (company_id, driver_id, at);
CREATE INDEX ON delivery.cash_entry (company_id, job_id) WHERE job_id IS NOT NULL;
CREATE INDEX ON delivery.location (company_id, at);
CREATE INDEX ON delivery.phone_action (company_id, saved_at);
CREATE INDEX ON delivery.job USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON delivery.job USING gin (recipient platform.gin_trgm_ops);
CREATE INDEX ON delivery.job USING gin (address platform.gin_trgm_ops);
CREATE INDEX ON delivery.job USING gin (source_number platform.gin_trgm_ops);
CREATE INDEX ON delivery.route USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON delivery.area USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON delivery.driver USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON delivery.vehicle USING gin (name platform.gin_trgm_ops);
