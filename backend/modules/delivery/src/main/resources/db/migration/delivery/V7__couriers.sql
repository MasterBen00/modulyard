-- Courier companies that bring parcels for us, what they cost, and how well they did.
CREATE TABLE delivery.courier (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    phone        text,
    track_url    text,
    usual_days   integer NOT NULL DEFAULT 2 CHECK (usual_days BETWEEN 0 AND 60),
    cash_percent numeric NOT NULL DEFAULT 0 CHECK (cash_percent BETWEEN 0 AND 100),
    no_cash      boolean NOT NULL DEFAULT false,
    note         text,
    UNIQUE (company_id, id)
);
CREATE TABLE delivery.courier_charge (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    area_id    uuid,
    up_to_kg   numeric CHECK (up_to_kg > 0),
    charge     numeric NOT NULL CHECK (charge >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.courier (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, area_id) REFERENCES delivery.area (company_id, id)
);
CREATE INDEX ON delivery.courier_charge (parent_id);
-- One line each time a courier takes a job.
CREATE TABLE delivery.consignment (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    job_id     uuid    NOT NULL,
    courier_id uuid    NOT NULL,
    number     text,
    price      numeric NOT NULL CHECK (price >= 0),
    sent_on    date    NOT NULL,
    state      text    NOT NULL DEFAULT 'OUT' CHECK (state IN ('OUT', 'DONE', 'BACK')),
    ended_on   date CHECK (ended_on >= sent_on),
    why        text,
    cash       numeric NOT NULL DEFAULT 0 CHECK (cash >= 0),
    settled_on date,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((state = 'OUT') = (ended_on IS NULL)),
    CHECK (settled_on IS NULL OR state <> 'OUT'),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id),
    FOREIGN KEY (company_id, courier_id) REFERENCES delivery.courier (company_id, id)
);
CREATE UNIQUE INDEX one_courier_at_a_time ON delivery.consignment (job_id) WHERE state = 'OUT';
CREATE INDEX ON delivery.consignment (courier_id, sent_on);
ALTER TABLE delivery.job ADD COLUMN courier_id uuid, ADD FOREIGN KEY (company_id, courier_id) REFERENCES delivery.courier (company_id, id);
ALTER TABLE delivery.parcel DROP CONSTRAINT parcel_place_check;
ALTER TABLE delivery.parcel ADD CONSTRAINT parcel_place_check CHECK (place IN ('DEPOT', 'DRIVER', 'COURIER', 'CUSTOMER'));
CALL platform.make_record_table('delivery.courier');
CALL platform.protect_company_table('delivery.courier');
CALL platform.protect_company_table('delivery.courier_charge');
CALL platform.protect_company_table('delivery.consignment');
