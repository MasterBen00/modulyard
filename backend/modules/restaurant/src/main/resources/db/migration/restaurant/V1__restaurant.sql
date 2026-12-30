CALL platform.open_module_schema('restaurant');
-- Lets the database compare a table and a time together, for the rule that nobody is promised a taken table.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;
CREATE TABLE restaurant.settings (
    company_id       uuid PRIMARY KEY REFERENCES platform.company,
    online           boolean NOT NULL DEFAULT false,
    menu_online      boolean NOT NULL DEFAULT false,
    note             text,
    most_online      integer NOT NULL DEFAULT 8 CHECK (most_online BETWEEN 1 AND 1000),
    notice_minutes   integer NOT NULL DEFAULT 60 CHECK (notice_minutes BETWEEN 0 AND 43200),
    window_days      integer NOT NULL DEFAULT 60 CHECK (window_days BETWEEN 1 AND 730),
    late_minutes     integer NOT NULL DEFAULT 15 CHECK (late_minutes BETWEEN 5 AND 240),
    deposit_from     integer CHECK (deposit_from BETWEEN 1 AND 1000),
    deposit_each     numeric CHECK (deposit_each > 0),
    cancel_hours     integer NOT NULL DEFAULT 24 CHECK (cancel_hours BETWEEN 0 AND 720),
    remind           boolean NOT NULL DEFAULT true,
    ask_feedback     boolean NOT NULL DEFAULT true
);
-- When guests can sit down, such as lunch on weekdays.
CREATE TABLE restaurant.service (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    opens        text    NOT NULL CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    last_seating text    NOT NULL CHECK (last_seating ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    step_minutes integer NOT NULL DEFAULT 15 CHECK (step_minutes BETWEEN 5 AND 240),
    minutes      integer NOT NULL DEFAULT 120 CHECK (minutes BETWEEN 15 AND 720),
    pace         integer CHECK (pace BETWEEN 1 AND 10000),
    covers_goal  integer CHECK (covers_goal BETWEEN 1 AND 100000),
    from_day     date,
    to_day       date,
    online       boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id), CHECK (last_seating >= opens), CHECK (to_day >= from_day)
);
CREATE TABLE restaurant.service_day (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    weekday text NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.service (company_id, id) ON DELETE CASCADE
);
CREATE TABLE restaurant.service_turn (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    people integer NOT NULL CHECK (people BETWEEN 1 AND 1000), minutes integer NOT NULL CHECK (minutes BETWEEN 15 AND 720),
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.service (company_id, id) ON DELETE CASCADE
);
CREATE TABLE restaurant.closed_day (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), starts_on date NOT NULL, ends_on date NOT NULL, service_id uuid,
    UNIQUE (company_id, id), CHECK (ends_on >= starts_on), FOREIGN KEY (company_id, service_id) REFERENCES restaurant.service (company_id, id)
);
-- What a table needs besides its seats at the till, and which tables can be pushed together.
CREATE TABLE restaurant.table_rule (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, table_id uuid NOT NULL, least integer NOT NULL DEFAULT 1 CHECK (least BETWEEN 1 AND 1000), online boolean NOT NULL DEFAULT true, walk_ins boolean NOT NULL DEFAULT false, about text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id)
);
CREATE TABLE restaurant.table_group (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), least integer NOT NULL CHECK (least BETWEEN 1 AND 1000), seats integer NOT NULL CHECK (seats BETWEEN 1 AND 1000), online boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id), CHECK (seats >= least)
);
CREATE TABLE restaurant.table_group_part (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, table_id uuid NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.table_group (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id)
);
CREATE TABLE restaurant.guest (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, contact_id uuid NOT NULL, allergies text, diet text, likes text, table_id uuid, birthday date, important boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id)
);
CREATE TABLE restaurant.reservation (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    number        text        NOT NULL,
    contact_id    uuid        NOT NULL,
    date          date        NOT NULL,
    time          text        NOT NULL CHECK (time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    people        integer     NOT NULL CHECK (people BETWEEN 1 AND 1000),
    minutes       integer     NOT NULL CHECK (minutes BETWEEN 15 AND 720),
    service_id    uuid,
    state         text        NOT NULL CHECK (state IN ('BOOKED', 'CONFIRMED', 'SEATED', 'DONE', 'NO_SHOW', 'CANCELLED')),
    channel       text        NOT NULL CHECK (channel IN ('PHONE', 'ONLINE', 'WALK_IN', 'EMAIL')),
    occasion      text,
    allergies     text,
    wishes        text,
    chairs        integer     CHECK (chairs BETWEEN 0 AND 100),
    note          text,
    outside       boolean     NOT NULL DEFAULT false,
    area          text,
    deposit       numeric     CHECK (deposit >= 0),
    event_id      uuid,
    starts_at     timestamptz NOT NULL,
    ends_at       timestamptz NOT NULL,
    seated_at     timestamptz,
    left_at       timestamptz,
    cancelled_at  timestamptz,
    cancel_reason text,
    late_cancel   boolean     NOT NULL DEFAULT false,
    told_for      timestamptz,
    reminded_at   timestamptz,
    feedback_key  uuid        NOT NULL DEFAULT gen_random_uuid(),
    booked_as     text,
    feedback_asked_at timestamptz,
    UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK (ends_at > starts_at),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, service_id) REFERENCES restaurant.service (company_id, id)
);
CREATE TABLE restaurant.reservation_table (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, table_id uuid NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.reservation (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id)
);
-- The database itself refuses to give a table to two parties at once, however many people click at the same moment.
CREATE TABLE restaurant.taken (
    company_id     uuid NOT NULL REFERENCES platform.company,
    reservation_id uuid NOT NULL,
    table_id       uuid NOT NULL,
    during         tstzrange NOT NULL,
    PRIMARY KEY (company_id, reservation_id, table_id),
    FOREIGN KEY (company_id, reservation_id) REFERENCES restaurant.reservation (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id),
    CONSTRAINT table_taken_once EXCLUDE USING gist (company_id WITH =, table_id WITH =, during WITH &&)
);
CREATE TABLE restaurant.waiting (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), phone text, people integer NOT NULL CHECK (people BETWEEN 1 AND 1000), quoted integer CHECK (quoted BETWEEN 0 AND 1440), area text, note text,
    state text NOT NULL CHECK (state IN ('WAITING', 'CALLED', 'SEATED', 'LEFT')), date date NOT NULL, came_at timestamptz NOT NULL, called_at timestamptz, ended_at timestamptz, reservation_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, reservation_id) REFERENCES restaurant.reservation (company_id, id)
);
CREATE TABLE restaurant.feedback (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, reservation_id uuid NOT NULL, contact_id uuid NOT NULL, date date NOT NULL, food integer NOT NULL CHECK (food BETWEEN 1 AND 5), service integer NOT NULL CHECK (service BETWEEN 1 AND 5), place integer CHECK (place BETWEEN 1 AND 5),
    comment text, answer text, answered_at timestamptz,
    UNIQUE (company_id, id), UNIQUE (company_id, reservation_id),
    FOREIGN KEY (company_id, reservation_id) REFERENCES restaurant.reservation (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
-- What guests want to know about a dish. Its price, recipe and ingredients are with the item and the till.
CREATE TABLE restaurant.dish (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, item_id uuid NOT NULL, part text, about text, diet text CHECK (diet IN ('VEGAN', 'VEGETARIAN', 'FISH', 'MEAT')), halal boolean NOT NULL DEFAULT false, spicy integer CHECK (spicy BETWEEN 0 AND 3),
    portion text, calories numeric CHECK (calories >= 0), protein numeric CHECK (protein >= 0), carbs numeric CHECK (carbs >= 0), fat numeric CHECK (fat >= 0), salt numeric CHECK (salt >= 0), online boolean NOT NULL DEFAULT true, checked_on date, place integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE restaurant.dish_allergen (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, allergen text NOT NULL, traces boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.dish (company_id, id) ON DELETE CASCADE
);
-- A menu with one price for each person.
CREATE TABLE restaurant.set_menu (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), price numeric NOT NULL CHECK (price > 0), least integer NOT NULL DEFAULT 1 CHECK (least >= 1), item_id uuid, about text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE restaurant.set_menu_dish (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, course text NOT NULL, dish text NOT NULL, dish_id uuid, each_makes numeric CHECK (each_makes > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.set_menu (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, dish_id) REFERENCES restaurant.dish (company_id, id)
);
CREATE TABLE restaurant.event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('HERE', 'AWAY')), date date NOT NULL, time text NOT NULL, minutes integer NOT NULL CHECK (minutes BETWEEN 15 AND 2880), people integer NOT NULL CHECK (people BETWEEN 1 AND 100000),
    final_on date, place text, allergies text, state text NOT NULL CHECK (state IN ('QUOTE', 'SENT', 'AGREED', 'DONE', 'CANCELLED', 'DECLINED')), valid_until date, deposit_percent numeric CHECK (deposit_percent BETWEEN 0 AND 100), deposit numeric, total numeric NOT NULL DEFAULT 0,
    plan text, note text, terms text, closes boolean NOT NULL DEFAULT false, agreed_at timestamptz, agreed_by text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
ALTER TABLE restaurant.reservation ADD FOREIGN KEY (company_id, event_id) REFERENCES restaurant.event (company_id, id);
CREATE TABLE restaurant.event_menu (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, menu_id uuid NOT NULL, people integer CHECK (people >= 1), price numeric CHECK (price >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.event (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, menu_id) REFERENCES restaurant.set_menu (company_id, id)
);
CREATE TABLE restaurant.event_extra (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, text text NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), price numeric NOT NULL, item_id uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.event (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE restaurant.event_person (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, member_id uuid NOT NULL REFERENCES platform.app_user, job text, starts text, ends text,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.event (company_id, id) ON DELETE CASCADE
);
-- The kitchen: what to prepare each day, how much, and until when it may be used.
CREATE TABLE restaurant.prep_item (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), station text, unit text NOT NULL, keeps_days integer NOT NULL DEFAULT 1 CHECK (keeps_days BETWEEN 0 AND 365), minutes integer CHECK (minutes BETWEEN 1 AND 1440), how text,
    monday numeric NOT NULL DEFAULT 0, tuesday numeric NOT NULL DEFAULT 0, wednesday numeric NOT NULL DEFAULT 0, thursday numeric NOT NULL DEFAULT 0, friday numeric NOT NULL DEFAULT 0, saturday numeric NOT NULL DEFAULT 0, sunday numeric NOT NULL DEFAULT 0, each_guest numeric CHECK (each_guest > 0),
    UNIQUE (company_id, id)
);
CREATE TABLE restaurant.prep_task (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, prep_item_id uuid NOT NULL, date date NOT NULL, need numeric NOT NULL, have numeric NOT NULL DEFAULT 0, made numeric, use_by date, done_by uuid REFERENCES platform.app_user, done_at timestamptz,
    UNIQUE (company_id, prep_item_id, date), FOREIGN KEY (company_id, prep_item_id) REFERENCES restaurant.prep_item (company_id, id)
);
CREATE TABLE restaurant.waste (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, date date NOT NULL, item_id uuid, what text, quantity numeric NOT NULL CHECK (quantity > 0), unit text, reason text NOT NULL, cost numeric CHECK (cost >= 0), station text, note text, photo uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE restaurant.safety_point (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL CHECK (kind IN ('TEMPERATURE', 'YES_NO')), low numeric, high numeric, times integer NOT NULL DEFAULT 1 CHECK (times BETWEEN 0 AND 24), every_days integer NOT NULL DEFAULT 1 CHECK (every_days BETWEEN 1 AND 366), what_to_do text,
    UNIQUE (company_id, id)
);
CREATE TABLE restaurant.safety_check (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, point_id uuid NOT NULL, date date NOT NULL, reading numeric, fine boolean NOT NULL, action text, note text,
    UNIQUE (company_id, id), CHECK (fine OR btrim(action) <> ''), FOREIGN KEY (company_id, point_id) REFERENCES restaurant.safety_point (company_id, id)
);
CREATE TABLE restaurant.tip_share (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, starts_on date NOT NULL, ends_on date NOT NULL, tips numeric NOT NULL DEFAULT 0, extra numeric NOT NULL DEFAULT 0, keep numeric NOT NULL DEFAULT 0, state text NOT NULL CHECK (state IN ('DRAFT', 'FINAL')), note text,
    UNIQUE (company_id, id), CHECK (ends_on >= starts_on)
);
CREATE TABLE restaurant.tip_part (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL, person text NOT NULL, job text, hours numeric NOT NULL CHECK (hours > 0), points numeric NOT NULL DEFAULT 1 CHECK (points > 0), amount numeric,
    FOREIGN KEY (company_id, parent_id) REFERENCES restaurant.tip_share (company_id, id) ON DELETE CASCADE
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['service', 'closed_day', 'table_rule', 'table_group', 'guest', 'reservation', 'waiting', 'feedback', 'dish', 'set_menu', 'event', 'prep_item', 'waste', 'safety_point', 'safety_check', 'tip_share'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'restaurant.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'restaurant' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'restaurant.' || t);
    END LOOP;
    -- Every foreign key of a line table is found by its record.
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'restaurant' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON restaurant.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_rule_for_a_table ON restaurant.table_rule (company_id, table_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_dish_for_an_item ON restaurant.dish (company_id, item_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX ON restaurant.reservation (company_id, feedback_key);
CREATE INDEX ON restaurant.reservation (company_id, date);
CREATE INDEX ON restaurant.reservation (company_id, contact_id);
CREATE INDEX ON restaurant.reservation (company_id, event_id) WHERE event_id IS NOT NULL;
CREATE INDEX ON restaurant.waiting (company_id, date);
CREATE INDEX ON restaurant.feedback (company_id, date);
CREATE INDEX ON restaurant.event (company_id, date);
CREATE INDEX ON restaurant.event (company_id, contact_id);
CREATE INDEX ON restaurant.waste (company_id, date);
CREATE INDEX ON restaurant.safety_check (company_id, point_id, date);
CREATE INDEX ON restaurant.prep_task (company_id, date);
