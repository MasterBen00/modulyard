-- What drivers earn for their routes, from a day on. A rate for one driver wins from the rate for everybody.
CREATE TABLE delivery.pay_rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    driver_id  uuid,
    from_date  date    NOT NULL,
    per_stop   numeric NOT NULL DEFAULT 0 CHECK (per_stop >= 0),
    per_failed numeric NOT NULL DEFAULT 0 CHECK (per_failed >= 0),
    per_km     numeric NOT NULL DEFAULT 0 CHECK (per_km >= 0),
    per_route  numeric NOT NULL DEFAULT 0 CHECK (per_route >= 0),
    per_hour   numeric NOT NULL DEFAULT 0 CHECK (per_hour >= 0),
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, driver_id) REFERENCES delivery.driver (company_id, id)
);
CALL platform.make_record_table('delivery.pay_rate');
CALL platform.protect_company_table('delivery.pay_rate');
CREATE TABLE delivery.claim (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    job_id     uuid NOT NULL,
    kind       text NOT NULL CHECK (kind IN ('DAMAGED', 'LOST', 'MISSING', 'LATE')),
    cause      text NOT NULL DEFAULT 'UNKNOWN' CHECK (cause IN ('UNKNOWN', 'DRIVER', 'PACKING', 'CUSTOMER', 'OTHER')),
    state      text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'ACCEPTED', 'REFUSED', 'PAID')),
    story      text NOT NULL,
    asked      numeric CHECK (asked >= 0),
    agreed     numeric CHECK (agreed >= 0),
    answer     text,
    came_on    date NOT NULL,
    decided_on date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'OPEN') = (decided_on IS NULL)),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id)
);
CALL platform.make_record_table('delivery.claim');
CALL platform.protect_company_table('delivery.claim');
CREATE INDEX ON delivery.claim (company_id, job_id);
