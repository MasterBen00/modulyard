CALL platform.open_module_schema('hotel');
-- Lets the database compare a room and its days together, for the rule that a room is never sold twice.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;
CREATE TABLE hotel.settings (
    company_id     uuid PRIMARY KEY REFERENCES platform.company,
    online         boolean NOT NULL DEFAULT false,
    note           text,
    terms          text,
    house_rules    text,
    comes          text    NOT NULL DEFAULT '15:00',
    leaves         text    NOT NULL DEFAULT '11:00',
    window_days    integer NOT NULL DEFAULT 365 CHECK (window_days BETWEEN 1 AND 1000),
    most_rooms     integer NOT NULL DEFAULT 5 CHECK (most_rooms BETWEEN 1 AND 100),
    weekend        text    NOT NULL DEFAULT 'FRIDAY,SATURDAY',
    tax_name       text    NOT NULL DEFAULT 'City tax',
    tax_each       numeric CHECK (tax_each > 0),
    tax_nights     integer CHECK (tax_nights BETWEEN 1 AND 365),
    tax_children   boolean NOT NULL DEFAULT false,
    inspect        boolean NOT NULL DEFAULT false,
    auto_close     boolean NOT NULL DEFAULT true,
    register       boolean NOT NULL DEFAULT true,
    keep_cards     integer NOT NULL DEFAULT 365 CHECK (keep_cards BETWEEN 1 AND 3650),
    remind_days    integer NOT NULL DEFAULT 2 CHECK (remind_days BETWEEN 0 AND 30)
);
CREATE TABLE hotel.room_type (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), about text, beds text, size numeric CHECK (size > 0), things text, photo uuid, photo_two uuid, photo_three uuid,
    people integer NOT NULL DEFAULT 2 CHECK (people BETWEEN 1 AND 100), most integer NOT NULL DEFAULT 2 CHECK (most BETWEEN 1 AND 100),
    adult_price numeric NOT NULL DEFAULT 0 CHECK (adult_price >= 0), child_price numeric NOT NULL DEFAULT 0 CHECK (child_price >= 0),
    clean_minutes integer NOT NULL DEFAULT 30 CHECK (clean_minutes BETWEEN 0 AND 600), item_id uuid, place integer NOT NULL DEFAULT 0, online boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id), CHECK (most >= people), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE hotel.room (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), type_id uuid NOT NULL, floor text, clean text NOT NULL DEFAULT 'CLEAN' CHECK (clean IN ('DIRTY', 'CLEAN', 'CHECKED')), next_to_id uuid, step_free boolean NOT NULL DEFAULT false, smoking boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, type_id) REFERENCES hotel.room_type (company_id, id), FOREIGN KEY (company_id, next_to_id) REFERENCES hotel.room (company_id, id)
);
-- What a night costs, and what the guest gets and may do for it.
CREATE TABLE hotel.plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), about text, base_id uuid, change_percent numeric CHECK (change_percent BETWEEN -100 AND 1000),
    board text NOT NULL DEFAULT 'NONE' CHECK (board IN ('NONE', 'BREAKFAST', 'HALF', 'FULL', 'ALL')), board_adult numeric NOT NULL DEFAULT 0 CHECK (board_adult >= 0), board_child numeric NOT NULL DEFAULT 0 CHECK (board_child >= 0), board_item_id uuid,
    least_nights integer CHECK (least_nights BETWEEN 1 AND 365), most_nights integer CHECK (most_nights BETWEEN 1 AND 365), least_ahead integer CHECK (least_ahead BETWEEN 0 AND 1000), most_ahead integer CHECK (most_ahead BETWEEN 0 AND 1000),
    from_day date, to_day date, free_days integer CHECK (free_days BETWEEN 0 AND 365), fee text NOT NULL DEFAULT 'FIRST' CHECK (fee IN ('FIRST', 'HALF', 'ALL')), deposit_percent numeric CHECK (deposit_percent BETWEEN 0 AND 100),
    code text, online boolean NOT NULL DEFAULT true, place integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), CHECK (to_day >= from_day), FOREIGN KEY (company_id, base_id) REFERENCES hotel.plan (company_id, id), FOREIGN KEY (company_id, board_item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE hotel.plan_price (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    type_id uuid NOT NULL, price numeric NOT NULL CHECK (price >= 0), weekend numeric CHECK (weekend >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES hotel.plan (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, type_id) REFERENCES hotel.room_type (company_id, id)
);
CREATE TABLE hotel.plan_longer (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    nights integer NOT NULL CHECK (nights BETWEEN 2 AND 365), percent numeric NOT NULL CHECK (percent > 0 AND percent <= 100),
    FOREIGN KEY (company_id, parent_id) REFERENCES hotel.plan (company_id, id) ON DELETE CASCADE
);
-- Other prices and rules for some days: high season, a fair in town, a closed week.
CREATE TABLE hotel.season (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), first_day date NOT NULL, last_day date NOT NULL, type_id uuid, plan_id uuid, percent numeric CHECK (percent BETWEEN -100 AND 1000), price numeric CHECK (price >= 0),
    least_nights integer CHECK (least_nights BETWEEN 1 AND 365), closed boolean NOT NULL DEFAULT false, no_arrival boolean NOT NULL DEFAULT false, no_departure boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), CHECK (last_day >= first_day), FOREIGN KEY (company_id, type_id) REFERENCES hotel.room_type (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES hotel.plan (company_id, id)
);
CREATE TABLE hotel.season_day (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, weekday text NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES hotel.season (company_id, id) ON DELETE CASCADE
);
CREATE TABLE hotel.extra (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), about text, price numeric NOT NULL CHECK (price >= 0), per text NOT NULL DEFAULT 'STAY' CHECK (per IN ('STAY', 'NIGHT', 'PERSON', 'PERSON_NIGHT')), item_id uuid, online boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE hotel.stay_group (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, arrival date NOT NULL, departure date NOT NULL, state text NOT NULL CHECK (state IN ('OPEN', 'SURE', 'OVER', 'CANCELLED')),
    pays text NOT NULL DEFAULT 'NOTHING' CHECK (pays IN ('NOTHING', 'ROOM', 'ALL')), plan_id uuid, release_on date, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK (departure > arrival), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES hotel.plan (company_id, id)
);
CREATE TABLE hotel.group_rooms (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    type_id uuid NOT NULL, rooms integer NOT NULL CHECK (rooms BETWEEN 1 AND 1000), people integer CHECK (people BETWEEN 1 AND 100), price numeric CHECK (price >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES hotel.stay_group (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, type_id) REFERENCES hotel.room_type (company_id, id)
);
CREATE TABLE hotel.reservation (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, contact_id uuid NOT NULL, guest text, arrival date NOT NULL, departure date NOT NULL, nights integer NOT NULL, type_id uuid NOT NULL, room_id uuid,
    adults integer NOT NULL CHECK (adults BETWEEN 1 AND 100), children integer NOT NULL DEFAULT 0 CHECK (children BETWEEN 0 AND 100), plan_id uuid, night_price numeric CHECK (night_price >= 0),
    state text NOT NULL CHECK (state IN ('OFFER', 'BOOKED', 'IN_HOUSE', 'OUT', 'NO_SHOW', 'CANCELLED')), channel text NOT NULL CHECK (channel IN ('PHONE', 'EMAIL', 'ONLINE', 'AGENT', 'WALK_IN')),
    agent_id uuid, agent_ref text, commission numeric CHECK (commission BETWEEN 0 AND 100), group_id uuid, outside boolean NOT NULL DEFAULT false,
    room_total numeric NOT NULL DEFAULT 0, extra_total numeric NOT NULL DEFAULT 0, tax_total numeric NOT NULL DEFAULT 0, total numeric NOT NULL DEFAULT 0, deposit numeric CHECK (deposit >= 0), free_until date, cancel_fee numeric, offer_until date,
    comes_at text, car text, wishes text, note text, do_not_disturb boolean NOT NULL DEFAULT false,
    in_at timestamptz, out_at timestamptz, cancelled_at timestamptz, cancel_reason text, stay_key uuid NOT NULL DEFAULT gen_random_uuid(), told text, reminded_at timestamptz, registered_at timestamptz,
    UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK (departure > arrival),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, agent_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, type_id) REFERENCES hotel.room_type (company_id, id),
    FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES hotel.plan (company_id, id), FOREIGN KEY (company_id, group_id) REFERENCES hotel.stay_group (company_id, id)
);
CREATE TABLE hotel.reservation_extra (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    extra_id uuid NOT NULL, quantity numeric NOT NULL DEFAULT 1 CHECK (quantity > 0), price numeric NOT NULL CHECK (price >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES hotel.reservation (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, extra_id) REFERENCES hotel.extra (company_id, id)
);
-- The agreed price of each night. It stays when a price list changes later.
CREATE TABLE hotel.night (
    company_id uuid NOT NULL REFERENCES platform.company, reservation_id uuid NOT NULL, date date NOT NULL, room numeric NOT NULL CHECK (room >= 0), board numeric NOT NULL DEFAULT 0 CHECK (board >= 0),
    PRIMARY KEY (company_id, reservation_id, date), FOREIGN KEY (company_id, reservation_id) REFERENCES hotel.reservation (company_id, id) ON DELETE CASCADE
);
CREATE TABLE hotel.calendar (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), room_id uuid NOT NULL, address text, out_key uuid NOT NULL DEFAULT gen_random_uuid(), read_at timestamptz, trouble text, ask uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id)
);
CREATE TABLE hotel.block (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), room_id uuid NOT NULL, first_day date NOT NULL, last_day date NOT NULL, reason text NOT NULL CHECK (reason IN ('REPAIR', 'OWN_USE', 'CLOSED', 'CALENDAR')), calendar_id uuid, outside_key text, note text,
    UNIQUE (company_id, id), CHECK (last_day >= first_day), FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id), FOREIGN KEY (company_id, calendar_id) REFERENCES hotel.calendar (company_id, id)
);
CREATE TABLE hotel.taken (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, room_id uuid NOT NULL, reservation_id uuid, block_id uuid, during daterange NOT NULL,
    CHECK (num_nonnulls(reservation_id, block_id) = 1), UNIQUE (company_id, reservation_id), UNIQUE (company_id, block_id),
    FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id), FOREIGN KEY (company_id, reservation_id) REFERENCES hotel.reservation (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, block_id) REFERENCES hotel.block (company_id, id) ON DELETE CASCADE,
    CONSTRAINT room_sold_once EXCLUDE USING gist (company_id WITH =, room_id WITH =, during WITH &&)
);
-- Who sleeps here, as the law in many countries asks. Removed by itself after some time.
CREATE TABLE hotel.guest_card (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), reservation_id uuid NOT NULL, contact_id uuid, born date, nationality text, document text CHECK (document IN ('PASSPORT', 'ID', 'LICENCE', 'OTHER')), document_number text, document_ends date, address text, purpose text CHECK (purpose IN ('HOLIDAY', 'WORK', 'OTHER')), signed_at timestamptz, online boolean NOT NULL DEFAULT false, checked boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, reservation_id) REFERENCES hotel.reservation (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE hotel.request (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL CHECK (kind IN ('WAKE_UP', 'TAXI', 'THING', 'CLEANING', 'REPAIR', 'COMPLAINT', 'OTHER')), reservation_id uuid, room_id uuid, date date NOT NULL, time text, member_id uuid, state text NOT NULL CHECK (state IN ('OPEN', 'DONE')), done_at timestamptz, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, reservation_id) REFERENCES hotel.reservation (company_id, id), FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id)
);
CREATE TABLE hotel.found (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), date date NOT NULL, room_id uuid, reservation_id uuid, kept_at text, photo uuid, state text NOT NULL CHECK (state IN ('KEPT', 'ASKED', 'RETURNED', 'GIVEN_AWAY')), keep_until date, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id), FOREIGN KEY (company_id, reservation_id) REFERENCES hotel.reservation (company_id, id)
);
CREATE TABLE hotel.cleaning (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, room_id uuid NOT NULL, date date NOT NULL, member_id uuid, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'STARTED', 'DONE', 'CHECKED', 'NOT_NOW')), started_at timestamptz, done_at timestamptz, done_by uuid, note text,
    UNIQUE (company_id, room_id, date), FOREIGN KEY (company_id, room_id) REFERENCES hotel.room (company_id, id)
);
-- The figures of a day when it was closed. Rooms that are built or sold later do not change them.
CREATE TABLE hotel.closed_day (
    company_id uuid NOT NULL REFERENCES platform.company, date date NOT NULL, rooms integer NOT NULL, blocked integer NOT NULL, sold integer NOT NULL, guests integer NOT NULL, came integer NOT NULL, went integer NOT NULL, room_income numeric NOT NULL, closed_at timestamptz NOT NULL DEFAULT now(), closed_by uuid,
    PRIMARY KEY (company_id, date)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['room_type', 'room', 'plan', 'season', 'extra', 'stay_group', 'reservation', 'calendar', 'block', 'guest_card', 'request', 'found'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'hotel.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'hotel' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'hotel.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'hotel' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON hotel.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_room_with_a_name ON hotel.room (company_id, lower(name)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_block_from_a_calendar ON hotel.block (company_id, calendar_id, outside_key) WHERE calendar_id IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX ON hotel.reservation (company_id, stay_key);
CREATE UNIQUE INDEX ON hotel.calendar (company_id, out_key);
CREATE INDEX ON hotel.reservation (company_id, arrival, departure);
CREATE INDEX ON hotel.reservation (company_id, departure);
CREATE INDEX ON hotel.reservation (company_id, contact_id);
CREATE INDEX ON hotel.reservation (company_id, group_id) WHERE group_id IS NOT NULL;
CREATE INDEX ON hotel.night (company_id, date);
CREATE INDEX ON hotel.room (company_id, type_id);
CREATE INDEX ON hotel.block (company_id, first_day, last_day);
CREATE INDEX ON hotel.season (company_id, first_day, last_day);
CREATE INDEX ON hotel.guest_card (company_id, reservation_id);
CREATE INDEX ON hotel.request (company_id, date, state);
CREATE INDEX ON hotel.found (company_id, date);
CREATE INDEX ON hotel.cleaning (company_id, date);
