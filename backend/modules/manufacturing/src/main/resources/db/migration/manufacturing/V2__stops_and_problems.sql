ALTER TABLE manufacturing.work_centre ADD COLUMN day_hours numeric NOT NULL DEFAULT 8 CHECK (day_hours > 0 AND day_hours <= 24);
-- Who may work here. Nobody in this list means everybody may.
CREATE TABLE manufacturing.operator (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    until_on   date,
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.work_centre (company_id, id)
);
CREATE TABLE manufacturing.stop (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL,
    centre_id  uuid        NOT NULL,
    why        text        NOT NULL CHECK (why IN ('BROKEN', 'SETUP', 'MATERIAL', 'PEOPLE', 'POWER', 'CARE', 'OTHER')),
    started_at timestamptz NOT NULL,
    ended_at   timestamptz CHECK (ended_at >= started_at),
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id)
);
CREATE INDEX ON manufacturing.stop (company_id, centre_id, started_at);
CREATE TABLE manufacturing.problem (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL DEFAULT 'Draft',
    title      text NOT NULL CHECK (btrim(title) <> ''),
    state      text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    date       date NOT NULL,
    item_id    uuid,
    order_id   uuid,
    check_id   uuid,
    person_id  uuid REFERENCES platform.app_user,
    what       text,
    first_help text,
    cause_kind text CHECK (cause_kind IN ('PEOPLE', 'MACHINE', 'MATERIAL', 'METHOD', 'MEASURING', 'PLACE')),
    cause      text,
    result     text,
    closed_on  date,
    UNIQUE (company_id, id),
    CHECK ((state = 'CLOSED') = (closed_on IS NOT NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, check_id) REFERENCES manufacturing.quality_check (company_id, id)
);
CREATE TABLE manufacturing.problem_action (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    what       text    NOT NULL,
    person_id  uuid    REFERENCES platform.app_user,
    until_on   date,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.problem (company_id, id)
);
CREATE INDEX ON manufacturing.operator (company_id, parent_id);
CREATE INDEX ON manufacturing.problem_action (company_id, parent_id);
CREATE INDEX ON manufacturing.problem (company_id, item_id);
CALL platform.make_record_table('manufacturing.stop');
CALL platform.make_record_table('manufacturing.problem');
CALL platform.protect_company_table('manufacturing.operator');
CALL platform.protect_company_table('manufacturing.stop');
CALL platform.protect_company_table('manufacturing.problem');
CALL platform.protect_company_table('manufacturing.problem_action');
