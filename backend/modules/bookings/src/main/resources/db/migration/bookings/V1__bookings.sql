CALL platform.open_module_schema('bookings');
-- Lets one constraint compare both who is booked and when.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;

CREATE TABLE bookings.settings (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL UNIQUE REFERENCES platform.company,
    code         text    NOT NULL UNIQUE,
    page_on      boolean NOT NULL DEFAULT false,
    title        text    NOT NULL,
    intro        text,
    email_note   text,
    hold_minutes integer NOT NULL DEFAULT 10 CHECK (hold_minutes BETWEEN 2 AND 60),
    remind_hours integer NOT NULL DEFAULT 24 CHECK (remind_hours BETWEEN 0 AND 336),
    offer_hours  integer NOT NULL DEFAULT 12 CHECK (offer_hours BETWEEN 1 AND 72)
);
-- A branch without a row uses the company's own time zone.
CREATE TABLE bookings.branch_zone (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    branch_id  uuid NOT NULL,
    time_zone  text NOT NULL,
    UNIQUE (company_id, branch_id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);

-- Working hours are clock times where the branch is. More than one line on a day makes a break between them.
CREATE TABLE bookings.schedule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE bookings.schedule_hours (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    weekday    text    NOT NULL CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    opens      text    NOT NULL CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    closes     text    NOT NULL CHECK (closes ~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'),
    CHECK (closes COLLATE "C" > opens COLLATE "C"),
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.schedule (company_id, id) ON DELETE CASCADE
);
CREATE TABLE bookings.schedule_break (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    weekday    text    CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    starts     text    NOT NULL CHECK (starts ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    ends       text    NOT NULL CHECK (ends ~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'),
    CHECK (ends COLLATE "C" > starts COLLATE "C"),
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.schedule (company_id, id) ON DELETE CASCADE
);
-- Other hours on one date. Without times it is closed that day.
CREATE TABLE bookings.special_date (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    opens      text    CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    closes     text    CHECK (closes ~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'),
    CHECK ((opens IS NULL) = (closes IS NULL)),
    CHECK (closes COLLATE "C" > opens COLLATE "C"),
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.schedule (company_id, id) ON DELETE CASCADE
);
CREATE TABLE bookings.resource (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    kind        text NOT NULL CHECK (kind IN ('PERSON', 'ROOM', 'THING')),
    schedule_id uuid NOT NULL,
    branch_id   uuid,
    user_id     uuid REFERENCES platform.app_user,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, schedule_id) REFERENCES bookings.schedule (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE bookings.day_off (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    starts_on   date NOT NULL,
    ends_on     date NOT NULL,
    resource_id uuid,
    branch_id   uuid,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, resource_id) REFERENCES bookings.resource (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE bookings.cancel_rule (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    free_hours   integer NOT NULL DEFAULT 24 CHECK (free_hours BETWEEN 0 AND 8760),
    late         text    NOT NULL DEFAULT 'ALLOW' CHECK (late IN ('ALLOW', 'ASK')),
    keep_percent numeric NOT NULL DEFAULT 100 CHECK (keep_percent BETWEEN 0 AND 100),
    most_moves   integer CHECK (most_moves >= 0),
    UNIQUE (company_id, id)
);

CREATE TABLE bookings.service (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL CHECK (btrim(name) <> ''),
    kind            text    NOT NULL CHECK (kind IN ('ONE', 'GROUP', 'CLASS')),
    capacity        integer NOT NULL DEFAULT 1 CHECK (capacity BETWEEN 1 AND 10000),
    minutes         integer NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    prepare_minutes integer NOT NULL DEFAULT 0 CHECK (prepare_minutes BETWEEN 0 AND 1440),
    clean_minutes   integer NOT NULL DEFAULT 0 CHECK (clean_minutes BETWEEN 0 AND 1440),
    step_minutes    integer NOT NULL DEFAULT 30 CHECK (step_minutes BETWEEN 5 AND 1440),
    item_id         uuid,
    price           numeric CHECK (price >= 0),
    per_person      boolean NOT NULL DEFAULT false,
    deposit_percent numeric CHECK (deposit_percent BETWEEN 0 AND 100),
    notice_hours    integer NOT NULL DEFAULT 0 CHECK (notice_hours BETWEEN 0 AND 8760),
    window_days     integer NOT NULL DEFAULT 60 CHECK (window_days BETWEEN 1 AND 730),
    cancel_rule_id  uuid,
    online          boolean NOT NULL DEFAULT false,
    branch_id       uuid,
    about           text,
    UNIQUE (company_id, id),
    CHECK (kind <> 'ONE' OR capacity = 1),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, cancel_rule_id) REFERENCES bookings.cancel_rule (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
-- Lines with the same need are choices: one of them is booked. Every need of a service is booked together.
CREATE TABLE bookings.service_need (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    need        text    NOT NULL CHECK (btrim(need) <> ''),
    resource_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.service (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, resource_id) REFERENCES bookings.resource (company_id, id)
);

CREATE TABLE bookings.session (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    service_id uuid        NOT NULL,
    date       date        NOT NULL,
    time       text        NOT NULL CHECK (time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    minutes    integer     NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    time_zone  text        NOT NULL,
    starts_at  timestamptz NOT NULL,
    ends_at    timestamptz NOT NULL,
    capacity   integer     NOT NULL CHECK (capacity >= 1),
    -- Places of bookings and of holds that had not ended, counted under a lock on this row.
    booked     integer     NOT NULL DEFAULT 0,
    state      text        NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'CANCELLED')),
    branch_id  uuid,
    outside_hours boolean  NOT NULL DEFAULT false,
    -- The same text for all that repeat together.
    series        text,
    note       text,
    UNIQUE (company_id, id),
    CHECK (ends_at > starts_at),
    CONSTRAINT never_over_capacity CHECK (booked BETWEEN 0 AND capacity),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE bookings.session_resource (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    resource_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.session (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, resource_id) REFERENCES bookings.resource (company_id, id)
);
CREATE TABLE bookings.booking (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    number        text        NOT NULL,
    service_id    uuid        NOT NULL,
    contact_id    uuid        NOT NULL,
    session_id    uuid,
    state         text        NOT NULL DEFAULT 'BOOKED' CHECK (state IN ('BOOKED', 'ARRIVED', 'DONE', 'NO_SHOW', 'CANCELLED')),
    -- What was agreed: a clock time in a time zone. The moments below follow from it.
    date          date        NOT NULL,
    time          text        NOT NULL CHECK (time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    minutes       integer     NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
    time_zone     text        NOT NULL,
    starts_at     timestamptz NOT NULL,
    ends_at       timestamptz NOT NULL,
    people        integer     NOT NULL DEFAULT 1 CHECK (people >= 1),
    price         numeric     NOT NULL DEFAULT 0 CHECK (price >= 0),
    deposit       numeric     NOT NULL DEFAULT 0 CHECK (deposit >= 0),
    channel       text        NOT NULL DEFAULT 'DESK' CHECK (channel IN ('DESK', 'ONLINE', 'WALK_IN')),
    outside_hours boolean     NOT NULL DEFAULT false,
    branch_id     uuid,
    -- The same text for all that repeat together.
    series        text,
    booked_as     text,
    customer_note text,
    note          text,
    moves         integer     NOT NULL DEFAULT 0,
    arrived_at    timestamptz,
    finished_at   timestamptz,
    cancelled_at  timestamptz,
    cancel_reason text,
    late          boolean     NOT NULL DEFAULT false,
    kept          numeric     NOT NULL DEFAULT 0 CHECK (kept >= 0),
    invoice_id    uuid,
    -- The start that the customer was last told about.
    told_for      timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_at > starts_at),
    CHECK (deposit <= price),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, session_id) REFERENCES bookings.session (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE TABLE bookings.booking_resource (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    resource_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.booking (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, resource_id) REFERENCES bookings.resource (company_id, id)
);
CREATE TABLE bookings.waiting (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    service_id uuid    NOT NULL,
    contact_id uuid    NOT NULL,
    session_id uuid,
    from_date  date    NOT NULL,
    to_date    date    NOT NULL,
    people     integer NOT NULL DEFAULT 1 CHECK (people >= 1),
    state      text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'OFFERED', 'BOOKED', 'CLOSED')),
    booking_id uuid,
    note       text,
    UNIQUE (company_id, id),
    CHECK (to_date >= from_date),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, session_id) REFERENCES bookings.session (company_id, id),
    FOREIGN KEY (company_id, booking_id) REFERENCES bookings.booking (company_id, id)
);
-- A place kept for a short time while someone fills in their details, or for the next person on the waiting list.
CREATE TABLE bookings.hold (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    token_hash bytea       NOT NULL UNIQUE,
    service_id uuid        NOT NULL,
    session_id uuid,
    date       date        NOT NULL,
    time       text        NOT NULL,
    people     integer     NOT NULL CHECK (people >= 1),
    waiting_id uuid,
    made_at    timestamptz NOT NULL DEFAULT now(),
    ends_at    timestamptz NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id),
    FOREIGN KEY (company_id, session_id) REFERENCES bookings.session (company_id, id),
    FOREIGN KEY (company_id, waiting_id) REFERENCES bookings.waiting (company_id, id)
);
-- Who and what is in use when, with preparation and cleaning time. The database refuses any overlap.
-- Rows of holds that ended are cleared by whoever needs the place next.
CREATE TABLE bookings.taken (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    resource_id uuid        NOT NULL,
    during      tstzrange   NOT NULL CHECK (NOT isempty(during)),
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL,
    booking_id  uuid,
    session_id  uuid,
    hold_id     uuid,
    CHECK (num_nonnulls(booking_id, session_id, hold_id) = 1),
    FOREIGN KEY (company_id, resource_id) REFERENCES bookings.resource (company_id, id),
    FOREIGN KEY (company_id, booking_id) REFERENCES bookings.booking (company_id, id),
    FOREIGN KEY (company_id, session_id) REFERENCES bookings.session (company_id, id),
    FOREIGN KEY (company_id, hold_id) REFERENCES bookings.hold (company_id, id) ON DELETE CASCADE,
    CONSTRAINT never_twice EXCLUDE USING gist (company_id WITH =, resource_id WITH =, during WITH &&)
);
-- Receipts in the books that belong to a booking.
CREATE TABLE bookings.payment (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    booking_id uuid        NOT NULL,
    receipt_id uuid        NOT NULL,
    made_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, receipt_id),
    FOREIGN KEY (company_id, booking_id) REFERENCES bookings.booking (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id)
);
-- One reminder for each agreed time, even when the job runs twice.
CREATE TABLE bookings.reminder (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    booking_id uuid        NOT NULL,
    starts_at  timestamptz NOT NULL,
    UNIQUE (company_id, booking_id, starts_at),
    FOREIGN KEY (company_id, booking_id) REFERENCES bookings.booking (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['schedule', 'resource', 'day_off', 'cancel_rule', 'service', 'session', 'booking', 'waiting'] LOOP
        CALL platform.make_record_table(('bookings.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'bookings' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('bookings.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON bookings.schedule_hours (company_id, parent_id);
CREATE INDEX ON bookings.schedule_break (company_id, parent_id);
CREATE INDEX ON bookings.special_date (company_id, parent_id);
CREATE INDEX ON bookings.service_need (company_id, parent_id);
CREATE INDEX ON bookings.session_resource (company_id, parent_id);
CREATE INDEX ON bookings.booking_resource (company_id, parent_id);
CREATE INDEX ON bookings.day_off (company_id, ends_on);
CREATE INDEX ON bookings.session (company_id, service_id, starts_at);
CREATE INDEX ON bookings.session (company_id, date);
CREATE INDEX ON bookings.booking (company_id, date);
CREATE INDEX ON bookings.booking (company_id, session_id) WHERE session_id IS NOT NULL;
CREATE INDEX ON bookings.booking (company_id, contact_id);
CREATE INDEX ON bookings.booking (company_id, series) WHERE series IS NOT NULL;
CREATE INDEX ON bookings.booking (company_id, invoice_id) WHERE invoice_id IS NOT NULL;
CREATE INDEX ON bookings.hold (company_id, session_id);
CREATE INDEX ON bookings.hold (company_id, ends_at);
CREATE INDEX ON bookings.taken (company_id, booking_id);
CREATE INDEX ON bookings.taken (company_id, session_id);
CREATE INDEX ON bookings.taken (company_id, hold_id);
CREATE INDEX ON bookings.payment (company_id, booking_id);
CREATE INDEX ON bookings.waiting (company_id, service_id, from_date) WHERE state = 'WAITING';
CREATE INDEX ON bookings.booking USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON bookings.booking USING gin (booked_as platform.gin_trgm_ops);
CREATE INDEX ON bookings.service USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON bookings.resource USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON bookings.session USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON bookings.waiting USING gin (name platform.gin_trgm_ops);
