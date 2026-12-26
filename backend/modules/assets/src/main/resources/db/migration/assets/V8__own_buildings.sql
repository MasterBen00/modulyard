-- Buildings the company uses itself: rooms, meters and the checks that come back every so often.
CREATE TABLE assets.premises (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    address    text,
    held       text NOT NULL CHECK (held IN ('OWNED', 'RENTED')),
    rent_until date,
    tell_days  integer CHECK (tell_days BETWEEN 1 AND 1000),
    area       numeric CHECK (area > 0),
    place_id   uuid,
    asset_id   uuid,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, place_id) REFERENCES assets.place (company_id, id),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);
CALL platform.make_record_table('assets.premises');
CALL platform.protect_company_table('assets.premises');

CREATE TABLE assets.room (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL,
    premises_id   uuid NOT NULL,
    floor         text,
    kind          text NOT NULL CHECK (kind IN ('OFFICE', 'MEETING', 'STORE', 'WORKSHOP', 'SALES', 'COMMON', 'PARKING', 'OTHER')),
    area          numeric CHECK (area > 0),
    seats         integer CHECK (seats >= 0),
    used          integer CHECK (used >= 0),
    department_id uuid,
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, premises_id) REFERENCES assets.premises (company_id, id)
);
CALL platform.make_record_table('assets.room');
CALL platform.protect_company_table('assets.room');

CREATE TABLE assets.utility (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    premises_id uuid NOT NULL,
    kind        text NOT NULL CHECK (kind IN ('ELECTRICITY', 'GAS', 'WATER', 'HEAT', 'OTHER')),
    number      text,
    unit        text NOT NULL,
    price       numeric CHECK (price >= 0),
    warn_above  integer CHECK (warn_above BETWEEN 1 AND 1000),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, premises_id) REFERENCES assets.premises (company_id, id)
);
CALL platform.make_record_table('assets.utility');
CALL platform.protect_company_table('assets.utility');

CREATE TABLE assets.utility_reading (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    utility_id uuid NOT NULL,
    date       date NOT NULL,
    value      numeric NOT NULL CHECK (value >= 0),
    restarted  boolean NOT NULL DEFAULT false,
    began_at   numeric CHECK (began_at >= 0),
    used       numeric,
    price      numeric,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, utility_id) REFERENCES assets.utility (company_id, id)
);
CALL platform.make_record_table('assets.utility_reading');
CALL platform.protect_company_table('assets.utility_reading');

CREATE TABLE assets.duty (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL,
    premises_id  uuid NOT NULL,
    checklist_id uuid NOT NULL,
    every_months integer NOT NULL CHECK (every_months BETWEEN 1 AND 120),
    next_on      date NOT NULL,
    days_before  integer NOT NULL DEFAULT 7 CHECK (days_before BETWEEN 0 AND 365),
    by_id        uuid,
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, premises_id) REFERENCES assets.premises (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES assets.checklist (company_id, id)
);
CALL platform.make_record_table('assets.duty');
CALL platform.protect_company_table('assets.duty');

CREATE TABLE assets.building_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    premises_id uuid NOT NULL,
    duty_id     uuid,
    due_on      date NOT NULL,
    done_on     date,
    by_id       uuid,
    state       text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')),
    problems    integer NOT NULL DEFAULT 0,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, premises_id) REFERENCES assets.premises (company_id, id),
    FOREIGN KEY (company_id, duty_id) REFERENCES assets.duty (company_id, id),
    UNIQUE (company_id, duty_id, due_on)
);
CALL platform.make_record_table('assets.building_check');
CALL platform.protect_company_table('assets.building_check');

CREATE TABLE assets.building_check_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    needed     boolean NOT NULL DEFAULT false,
    result     text CHECK (result IN ('FINE', 'PROBLEM', 'NOT_HERE')),
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.building_check (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON assets.building_check_line (company_id, parent_id);
CALL platform.protect_company_table('assets.building_check_line');
CREATE INDEX ON assets.room (company_id, premises_id);
CREATE INDEX ON assets.utility (company_id, premises_id);
CREATE INDEX ON assets.utility_reading (company_id, utility_id, date);
CREATE INDEX ON assets.duty (company_id, next_on);
CREATE INDEX ON assets.building_check (company_id, premises_id);
