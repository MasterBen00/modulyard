CALL platform.open_module_schema('gym');
CREATE TABLE gym.settings (
    company_id    uuid PRIMARY KEY REFERENCES platform.company,
    page_open     boolean NOT NULL DEFAULT false,
    note          text,
    places        integer CHECK (places > 0),
    stay_minutes  integer NOT NULL DEFAULT 75 CHECK (stay_minutes BETWEEN 10 AND 600),
    risk_days     integer NOT NULL DEFAULT 14 CHECK (risk_days BETWEEN 3 AND 180),
    weight_unit   text    NOT NULL DEFAULT 'KG' CHECK (weight_unit IN ('KG', 'LB')),
    length_unit   text    NOT NULL DEFAULT 'CM' CHECK (length_unit IN ('CM', 'IN')),
    need_health   boolean NOT NULL DEFAULT true,
    miss_mail     boolean NOT NULL DEFAULT false,
    birthday_mail boolean NOT NULL DEFAULT false,
    auto_charge   boolean NOT NULL DEFAULT false
);
CREATE TABLE gym.question (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), place integer NOT NULL DEFAULT 0, stop boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CREATE TABLE gym.member (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, card_id uuid, subscription_id uuid, trainer_id uuid REFERENCES platform.app_user,
    state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'LEFT')), joined_on date NOT NULL, left_on date, left_why text,
    born date, sex text CHECK (sex IN ('WOMAN', 'MAN', 'OTHER')), photo uuid, height numeric CHECK (height > 0), aim text, level text CHECK (level IN ('NEW', 'SOME', 'GOOD')), days_a_week integer CHECK (days_a_week BETWEEN 1 AND 7),
    emergency text, health text, health_state text NOT NULL DEFAULT 'NONE' CHECK (health_state IN ('NONE', 'OK', 'ASK', 'CLEARED')), health_on date,
    board boolean NOT NULL DEFAULT false, news boolean NOT NULL DEFAULT true, missed_on date, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, card_id) REFERENCES subscriptions.card (company_id, id), FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
CREATE TABLE gym.exercise (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), muscle text NOT NULL CHECK (muscle IN ('LEGS', 'CHEST', 'BACK', 'SHOULDERS', 'ARMS', 'CORE', 'WHOLE', 'HEART')), also text,
    kind text NOT NULL DEFAULT 'WEIGHT' CHECK (kind IN ('WEIGHT', 'BODY', 'TIME', 'DISTANCE')), equipment text, level text CHECK (level IN ('NEW', 'SOME', 'GOOD')), about text, mistakes text, video text, photo uuid, instead_id uuid,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, instead_id) REFERENCES gym.exercise (company_id, id)
);
CREATE TABLE gym.programme (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), aim text, level text CHECK (level IN ('NEW', 'SOME', 'GOOD')), weeks integer NOT NULL DEFAULT 8 CHECK (weeks BETWEEN 1 AND 104), about text,
    UNIQUE (company_id, id)
);
CREATE TABLE gym.programme_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    day text NOT NULL, exercise_id uuid NOT NULL, sets integer NOT NULL DEFAULT 3 CHECK (sets BETWEEN 1 AND 30), reps text, rest integer CHECK (rest BETWEEN 0 AND 3600), step numeric CHECK (step >= 0), note text,
    FOREIGN KEY (company_id, parent_id) REFERENCES gym.programme (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, exercise_id) REFERENCES gym.exercise (company_id, id)
);
CREATE TABLE gym.plan (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, programme_id uuid, starts_on date NOT NULL, ends_on date NOT NULL, state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'DONE')), about text,
    CHECK (ends_on >= starts_on), UNIQUE (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id), FOREIGN KEY (company_id, programme_id) REFERENCES gym.programme (company_id, id)
);
CREATE TABLE gym.plan_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    day text NOT NULL, exercise_id uuid NOT NULL, sets integer NOT NULL DEFAULT 3 CHECK (sets BETWEEN 1 AND 30), reps text, weight numeric CHECK (weight >= 0), rest integer CHECK (rest BETWEEN 0 AND 3600), step numeric CHECK (step >= 0), note text,
    FOREIGN KEY (company_id, parent_id) REFERENCES gym.plan (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, exercise_id) REFERENCES gym.exercise (company_id, id)
);
CREATE TABLE gym.workout (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, plan_id uuid, day text, date date NOT NULL, minutes integer CHECK (minutes BETWEEN 1 AND 1440), feeling text CHECK (feeling IN ('1', '2', '3', '4', '5')), text text, reply text,
    bests text, volume numeric NOT NULL DEFAULT 0, distance numeric NOT NULL DEFAULT 0, online boolean NOT NULL DEFAULT false, request_id uuid,
    UNIQUE (company_id, id), UNIQUE (company_id, member_id, request_id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id), FOREIGN KEY (company_id, plan_id) REFERENCES gym.plan (company_id, id)
);
CREATE TABLE gym.workout_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    exercise_id uuid NOT NULL, weight numeric CHECK (weight >= 0), reps integer CHECK (reps BETWEEN 0 AND 10000), seconds integer CHECK (seconds >= 0), distance numeric CHECK (distance >= 0), warm_up boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES gym.workout (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, exercise_id) REFERENCES gym.exercise (company_id, id)
);
CREATE TABLE gym.measure (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, date date NOT NULL, weight numeric CHECK (weight > 0), fat numeric CHECK (fat BETWEEN 0 AND 100), muscle numeric CHECK (muscle > 0), chest numeric CHECK (chest > 0), waist numeric CHECK (waist > 0), hips numeric CHECK (hips > 0), arm numeric CHECK (arm > 0), thigh numeric CHECK (thigh > 0),
    pulse integer CHECK (pulse BETWEEN 20 AND 250), photo uuid, text text, online boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id)
);
CREATE TABLE gym.goal (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('WEIGHT', 'FAT', 'WAIST', 'LIFT', 'VISITS', 'OTHER')), exercise_id uuid, first numeric, target numeric, now numeric, until date, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'REACHED', 'MISSED')), reached_on date, starts_on date NOT NULL, text text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id), FOREIGN KEY (company_id, exercise_id) REFERENCES gym.exercise (company_id, id)
);
CREATE TABLE gym.health (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, date date NOT NULL, state text NOT NULL CHECK (state IN ('OK', 'ASK', 'CLEARED')), signed text NOT NULL, text text, cleared_on date, online boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id)
);
CREATE TABLE gym.health_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
    question text NOT NULL, yes boolean NOT NULL DEFAULT false, stop boolean NOT NULL DEFAULT false, text text,
    FOREIGN KEY (company_id, parent_id) REFERENCES gym.health (company_id, id) ON DELETE CASCADE
);
CREATE TABLE gym.locker (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), area text, size text, price numeric CHECK (price >= 0), broken boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id)
);
CREATE TABLE gym.rent (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, locker_id uuid NOT NULL, member_id uuid NOT NULL, first_day date NOT NULL, last_day date, price numeric NOT NULL DEFAULT 0 CHECK (price >= 0), key_number text, state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'ENDED')), ended_on date, note text,
    CHECK (last_day >= first_day), UNIQUE (company_id, id), FOREIGN KEY (company_id, locker_id) REFERENCES gym.locker (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id)
);
-- Who came in at our desk. Doors with cards and classes write their own; a day counts once.
CREATE TABLE gym.visit (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, member_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(), left_at timestamptz, by_id uuid REFERENCES platform.app_user, why text,
    CHECK (left_at >= at), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id) ON DELETE CASCADE
);
CREATE TABLE gym.challenge (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL CHECK (kind IN ('VISITS', 'WORKOUTS', 'VOLUME', 'DISTANCE', 'MINUTES')), first_day date NOT NULL, last_day date NOT NULL, target numeric CHECK (target > 0), prize text, about text, open boolean NOT NULL DEFAULT false,
    CHECK (last_day >= first_day), UNIQUE (company_id, id)
);
CREATE TABLE gym.entry (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, challenge_id uuid NOT NULL, member_id uuid NOT NULL, at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, challenge_id, member_id), FOREIGN KEY (company_id, challenge_id) REFERENCES gym.challenge (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id) ON DELETE CASCADE
);
CREATE TABLE gym.care (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, member_id uuid NOT NULL, date date NOT NULL, how text NOT NULL CHECK (how IN ('CALL', 'MAIL', 'MESSAGE', 'TALK')), result text NOT NULL CHECK (result IN ('COMING', 'LATER', 'SILENT', 'UNHAPPY', 'LEAVES')), text text, next_on date, done boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id)
);
CREATE TABLE gym.trial (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), email text, phone text, came_from text CHECK (came_from IN ('WALK_IN', 'FRIEND', 'WEB', 'SOCIAL', 'PAPER', 'OTHER')), aim text, wishes text, visit_at timestamptz, told_for timestamptz, state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'BOOKED', 'CAME', 'JOINED', 'LOST')), lost_why text, member_id uuid, online boolean NOT NULL DEFAULT false, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id)
);
-- The address of the page of a member.
CREATE TABLE gym.page_key (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, member_id uuid NOT NULL, key uuid NOT NULL DEFAULT gen_random_uuid(), sent_at timestamptz,
    UNIQUE (company_id, key), UNIQUE (company_id, member_id), FOREIGN KEY (company_id, member_id) REFERENCES gym.member (company_id, id) ON DELETE CASCADE
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['question', 'member', 'exercise', 'programme', 'plan', 'workout', 'measure', 'goal', 'health', 'locker', 'rent', 'challenge', 'care', 'trial'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'gym.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'gym' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'gym.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'gym' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON gym.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_member_a_contact ON gym.member (company_id, contact_id) WHERE state = 'ACTIVE' AND archived_at IS NULL;
CREATE UNIQUE INDEX one_member_a_card ON gym.member (company_id, card_id) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_plan_at_a_time ON gym.plan (company_id, member_id) WHERE state = 'ACTIVE' AND archived_at IS NULL;
CREATE UNIQUE INDEX one_member_a_locker ON gym.rent (company_id, locker_id) WHERE state = 'ACTIVE' AND archived_at IS NULL;
CREATE INDEX ON gym.member (company_id, trainer_id);
CREATE INDEX ON gym.member (company_id, contact_id);
CREATE INDEX ON gym.member (company_id, subscription_id);
CREATE INDEX ON gym.plan (company_id, member_id, starts_on);
CREATE INDEX ON gym.workout (company_id, member_id, date);
CREATE INDEX ON gym.workout_line (company_id, exercise_id);
CREATE INDEX ON gym.measure (company_id, member_id, date);
CREATE INDEX ON gym.goal (company_id, member_id);
CREATE INDEX ON gym.health (company_id, member_id, date);
CREATE INDEX ON gym.rent (company_id, member_id);
CREATE INDEX ON gym.visit (company_id, member_id, at DESC);
CREATE INDEX ON gym.visit (company_id, at DESC);
CREATE INDEX ON gym.challenge (company_id, last_day);
CREATE INDEX ON gym.entry (company_id, member_id);
CREATE INDEX ON gym.care (company_id, member_id, date);
CREATE INDEX ON gym.trial (company_id, state);
