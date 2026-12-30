CALL platform.open_module_schema('events');

CREATE TABLE events.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, page_open boolean NOT NULL DEFAULT false, note text, how_to_pay text, hold_minutes int NOT NULL DEFAULT 15 CHECK (hold_minutes BETWEEN 5 AND 120), offer_hours int NOT NULL DEFAULT 24 CHECK (offer_hours BETWEEN 1 AND 168),
    remind boolean NOT NULL DEFAULT true, thanks boolean NOT NULL DEFAULT true, walk_in_id uuid
);
-- Where it takes place, with its areas and seats.
CREATE TABLE events.hall (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), address text, directions text, note text, UNIQUE (company_id, id)
);
CREATE TABLE events.hall_area (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL CHECK (kind IN ('SEATS', 'FREE')), places int CHECK (places > 0),
    seat_rows int CHECK (seat_rows BETWEEN 1 AND 100), seats int CHECK (seats BETWEEN 1 AND 100), letters boolean NOT NULL DEFAULT true, missing text, wheelchair text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES events.hall (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'CANCELLED')), category text, hall_id uuid, place text, online_link text,
    starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL, doors_at timestamptz, about text, picture uuid, listed boolean NOT NULL DEFAULT true, most_people int CHECK (most_people > 0), sales_until timestamptz, most_per_booking int NOT NULL DEFAULT 10 CHECK (most_per_booking BETWEEN 1 AND 100),
    pay_later boolean NOT NULL DEFAULT false, pay_days int NOT NULL DEFAULT 7 CHECK (pay_days BETWEEN 1 AND 90), fee numeric NOT NULL DEFAULT 0 CHECK (fee >= 0), tax_group_id uuid, cancel_days int CHECK (cancel_days BETWEEN 0 AND 365), daily boolean NOT NULL DEFAULT false,
    rules text, note text, told text, UNIQUE (company_id, id), CHECK (ends_at > starts_at), FOREIGN KEY (company_id, hall_id) REFERENCES events.hall (company_id, id)
);
-- The kinds of tickets.
CREATE TABLE events.event_kind (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), about text, area text, price numeric NOT NULL DEFAULT 0 CHECK (price >= 0), places int CHECK (places > 0),
    from_on date, until_on date, hidden boolean NOT NULL DEFAULT false, UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES events.event (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.event_programme (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, at timestamptz NOT NULL, title text NOT NULL CHECK (btrim(title) <> ''), who text, room text, about text,
    FOREIGN KEY (company_id, parent_id) REFERENCES events.event (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.event_question (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, text text NOT NULL CHECK (btrim(text) <> ''), kind text NOT NULL CHECK (kind IN ('TEXT', 'YES_NO', 'CHOICE')), choices text, each boolean NOT NULL DEFAULT false, needed boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES events.event (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.event_crew (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), job text, from_at timestamptz, until_at timestamptz, phone text,
    FOREIGN KEY (company_id, parent_id) REFERENCES events.event (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.event_cost (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, text text NOT NULL CHECK (btrim(text) <> ''), income boolean NOT NULL DEFAULT false, planned numeric NOT NULL DEFAULT 0 CHECK (planned >= 0), actual numeric CHECK (actual >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES events.event (company_id, id) ON DELETE CASCADE
);
CREATE TABLE events.code (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (name ~ '^[A-Z0-9-]{3,30}$'), event_id uuid, percent numeric NOT NULL DEFAULT 0 CHECK (percent BETWEEN 0 AND 100), amount numeric NOT NULL DEFAULT 0 CHECK (amount >= 0),
    most int CHECK (most > 0), until_on date, opens boolean NOT NULL DEFAULT false, note text, UNIQUE (company_id, id), FOREIGN KEY (company_id, event_id) REFERENCES events.event (company_id, id)
);
CREATE TABLE events.booking (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, event_id uuid NOT NULL, contact_id uuid NOT NULL, name text NOT NULL, email text, phone text, state text NOT NULL CHECK (state IN ('HELD', 'RESERVED', 'CONFIRMED', 'CANCELLED')),
    channel text NOT NULL CHECK (channel IN ('ONLINE', 'DESK', 'WAITING')), hold_until timestamptz, places int NOT NULL DEFAULT 0, fee numeric NOT NULL DEFAULT 0, total numeric NOT NULL DEFAULT 0 CHECK (total >= 0), saved numeric NOT NULL DEFAULT 0, code_id uuid, confirmed_at timestamptz, cancelled_at timestamptz,
    stars int CHECK (stars BETWEEN 1 AND 5), stars_text text, billed boolean NOT NULL DEFAULT false, reminded_at timestamptz, thanked_at timestamptz, key uuid NOT NULL DEFAULT gen_random_uuid(), note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), UNIQUE (company_id, key), FOREIGN KEY (company_id, event_id) REFERENCES events.event (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, code_id) REFERENCES events.code (company_id, id)
);
CREATE TABLE events.ticket (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, code text NOT NULL, name text NOT NULL, email text, booking_id uuid NOT NULL, event_id uuid NOT NULL, kind_id text NOT NULL, kind text NOT NULL, area text, seat text, price numeric NOT NULL CHECK (price >= 0),
    state text NOT NULL CHECK (state IN ('HELD', 'VALID', 'USED', 'CANCELLED')), came_at timestamptz,
    UNIQUE (company_id, id), UNIQUE (company_id, code), FOREIGN KEY (company_id, booking_id) REFERENCES events.booking (company_id, id), FOREIGN KEY (company_id, event_id) REFERENCES events.event (company_id, id)
);
-- One line for each time somebody goes in.
CREATE TABLE events.entry (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, ticket_id uuid NOT NULL, on_date date NOT NULL, at timestamptz NOT NULL, user_id uuid, UNIQUE (company_id, ticket_id, on_date), FOREIGN KEY (company_id, ticket_id) REFERENCES events.ticket (company_id, id)
);
CREATE TABLE events.answer (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, booking_id uuid NOT NULL, ticket_id uuid, question_id uuid, question text NOT NULL, text text NOT NULL,
    FOREIGN KEY (company_id, booking_id) REFERENCES events.booking (company_id, id), FOREIGN KEY (company_id, ticket_id) REFERENCES events.ticket (company_id, id)
);
CREATE TABLE events.waiting (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, email text NOT NULL, phone text, event_id uuid NOT NULL, kind_id text NOT NULL, kind text NOT NULL, places int NOT NULL CHECK (places BETWEEN 1 AND 100), state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'OFFERED', 'CANCELLED')), booking_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, event_id) REFERENCES events.event (company_id, id), FOREIGN KEY (company_id, booking_id) REFERENCES events.booking (company_id, id)
);
-- What was written to everybody who comes.
CREATE TABLE events.letter (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, event_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(), subject text NOT NULL, text text NOT NULL, people int NOT NULL, user_id uuid, FOREIGN KEY (company_id, event_id) REFERENCES events.event (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['hall', 'event', 'code', 'booking', 'ticket', 'waiting'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'events.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'events' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'events.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'events' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON events.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
-- A seat belongs to one person, whatever happens at the same moment.
CREATE UNIQUE INDEX seat_once ON events.ticket (company_id, event_id, lower(area), seat) WHERE seat IS NOT NULL AND state <> 'CANCELLED';
CREATE UNIQUE INDEX code_once ON events.code (company_id, name) WHERE archived_at IS NULL;
CREATE INDEX ON events.event (company_id, starts_at);
CREATE INDEX ON events.ticket (company_id, event_id, state);
CREATE INDEX ON events.ticket (company_id, booking_id);
CREATE INDEX ON events.booking (company_id, event_id, state);
CREATE INDEX ON events.booking (company_id, contact_id);
CREATE INDEX ON events.booking (company_id, code_id);
CREATE INDEX ON events.booking (company_id, hold_until) WHERE state IN ('HELD', 'RESERVED');
CREATE INDEX ON events.waiting (company_id, event_id, state);
CREATE INDEX ON events.answer (company_id, booking_id);
CREATE INDEX ON events.letter (company_id, event_id);
