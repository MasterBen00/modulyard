CREATE TABLE risk.plan (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    kind        text    NOT NULL CHECK (kind IN ('FIRE', 'QUAKE', 'FLOOD', 'INJURY', 'SPILL', 'POWER', 'DATA', 'OTHER')),
    steps       text    NOT NULL,
    meeting     text,
    drill_months integer CHECK (drill_months BETWEEN 1 AND 60),
    last_drill  date,
    person_id   uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id)
);
CREATE TABLE risk.plan_contact (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    phone      text    NOT NULL,
    what       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.plan (company_id, id)
);
CREATE TABLE risk.drill (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    plan_id    uuid    NOT NULL,
    date       date    NOT NULL,
    people     integer CHECK (people >= 0),
    minutes    numeric CHECK (minutes >= 0),
    went       text    NOT NULL CHECK (went IN ('WELL', 'PARTLY', 'BADLY')),
    learned    text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES risk.plan (company_id, id)
);
CREATE TABLE risk.substance (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    maker      text,
    dangers    text[],
    place      text NOT NULL,
    amount     text,
    wear       text,
    first_aid  text,
    sheet_file uuid,
    sheet_on   date,
    UNIQUE (company_id, id)
);
CREATE TABLE risk.gear (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    person_id   uuid NOT NULL REFERENCES platform.app_user,
    given_on    date NOT NULL,
    replace_on  date,
    returned_on date CHECK (returned_on >= given_on),
    note        text,
    UNIQUE (company_id, id)
);
CREATE TABLE risk.exception (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    name           text NOT NULL CHECK (btrim(name) <> ''),
    requirement_id uuid,
    why            text NOT NULL,
    instead        text,
    until_on       date NOT NULL,
    state          text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'ALLOWED', 'REFUSED', 'ENDED')),
    asked_by_id    uuid REFERENCES platform.app_user,
    decided_by_id  uuid REFERENCES platform.app_user,
    decided_on     date,
    UNIQUE (company_id, id),
    CHECK (decided_by_id IS DISTINCT FROM asked_by_id OR decided_by_id IS NULL),
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);
-- What was used or thrown away. The company enters the factor itself, from the source it has to use.
CREATE TABLE risk.reading (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('ELECTRICITY', 'GAS', 'FUEL', 'WATER', 'WASTE', 'RECYCLED', 'OTHER')),
    date       date    NOT NULL,
    place      text,
    amount     numeric NOT NULL CHECK (amount >= 0),
    unit       text    NOT NULL,
    factor     numeric CHECK (factor >= 0),
    source     text,
    UNIQUE (company_id, id)
);
CREATE INDEX ON risk.plan_contact (company_id, parent_id);
CREATE INDEX ON risk.drill (company_id, plan_id);
CREATE INDEX ON risk.gear (company_id, person_id);
CREATE INDEX ON risk.reading (company_id, date);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['plan', 'drill', 'substance', 'gear', 'exception', 'reading'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'risk.' || name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['plan', 'plan_contact', 'drill', 'substance', 'gear', 'exception', 'reading'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'risk.' || name);
    END LOOP;
END $$;
