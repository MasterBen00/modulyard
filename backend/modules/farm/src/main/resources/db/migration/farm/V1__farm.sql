CALL platform.open_module_schema('farm');

CREATE TABLE farm.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, area_unit text NOT NULL DEFAULT 'HA' CHECK (area_unit IN ('HA', 'ACRE', 'SQM')), weight_unit text NOT NULL DEFAULT 'KG' CHECK (weight_unit IN ('KG', 'LB')), warehouse_id uuid,
    hour_cost numeric NOT NULL DEFAULT 0 CHECK (hour_cost >= 0), page_open boolean NOT NULL DEFAULT false, note text, show_field boolean NOT NULL DEFAULT true, ready_days int NOT NULL DEFAULT 7 CHECK (ready_days BETWEEN 1 AND 60), due_days int NOT NULL DEFAULT 14 CHECK (due_days BETWEEN 1 AND 90),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id)
);
CREATE TABLE farm.field (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL DEFAULT 'FIELD' CHECK (kind IN ('FIELD', 'GREENHOUSE', 'ORCHARD', 'PASTURE', 'BARN', 'POND', 'OTHER')), area numeric NOT NULL CHECK (area > 0), soil text CHECK (soil IN ('SAND', 'LOAM', 'CLAY', 'SILT', 'PEAT', 'CHALK')), ph numeric CHECK (ph BETWEEN 0 AND 14), tested_on date,
    owned text NOT NULL DEFAULT 'OWN' CHECK (owned IN ('OWN', 'RENTED')), landlord_id uuid, rent numeric CHECK (rent >= 0), rent_until date, watered boolean NOT NULL DEFAULT false, organic_since date, latitude numeric CHECK (latitude BETWEEN -90 AND 90), longitude numeric CHECK (longitude BETWEEN -180 AND 180),
    enter_from timestamptz, place int NOT NULL DEFAULT 0, photo uuid, note text, UNIQUE (company_id, id), FOREIGN KEY (company_id, landlord_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE farm.crop (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), variety text, family text, rest_years int NOT NULL DEFAULT 0 CHECK (rest_years BETWEEN 0 AND 20), days int CHECK (days > 0), item_id uuid NOT NULL, expected numeric CHECK (expected > 0), keeps_days int CHECK (keeps_days > 0), spacing text, about text, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- The usual work for a crop, counted from the day it is sown.
CREATE TABLE farm.crop_step (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    day int NOT NULL CHECK (day BETWEEN -400 AND 4000), kind text NOT NULL, text text NOT NULL, item_id uuid, per_area numeric CHECK (per_area > 0),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES farm.crop (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- What the label of a spray, a fertiliser or a medicine asks for.
CREATE TABLE farm.product (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), kind text NOT NULL DEFAULT 'SPRAY' CHECK (kind IN ('SPRAY', 'FERTILISER', 'MEDICINE')), item_id uuid, substance text, approval text, approved_until date, organic boolean NOT NULL DEFAULT false, most_per_area numeric CHECK (most_per_area > 0), most_times int CHECK (most_times > 0),
    harvest_days int NOT NULL DEFAULT 0 CHECK (harvest_days BETWEEN 0 AND 730), enter_hours int NOT NULL DEFAULT 0 CHECK (enter_hours BETWEEN 0 AND 720), milk_days int NOT NULL DEFAULT 0 CHECK (milk_days BETWEEN 0 AND 730), meat_days int NOT NULL DEFAULT 0 CHECK (meat_days BETWEEN 0 AND 730), dose text, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE farm.planting (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, title text NOT NULL, field_id uuid NOT NULL, crop_id uuid NOT NULL, area numeric NOT NULL CHECK (area > 0), state text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'GROWING', 'HARVEST', 'DONE', 'FAILED', 'CANCELLED')), sow_on date NOT NULL, sown_on date, ready_on date, finished_on date,
    expected numeric CHECK (expected >= 0), harvested numeric NOT NULL DEFAULT 0 CHECK (harvested >= 0), harvest_from date, wait_reason text, why text, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, field_id) REFERENCES farm.field (company_id, id), FOREIGN KEY (company_id, crop_id) REFERENCES farm.crop (company_id, id)
);
CREATE TABLE farm.herd (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), species text NOT NULL DEFAULT 'CATTLE' CHECK (species IN ('CATTLE', 'BUFFALO', 'SHEEP', 'GOATS', 'PIGS', 'POULTRY', 'DUCKS', 'HORSES', 'BEES', 'FISH', 'RABBITS', 'OTHER')), purpose text NOT NULL DEFAULT 'MIXED' CHECK (purpose IN ('MILK', 'MEAT', 'EGGS', 'WOOL', 'HONEY', 'BREEDING', 'MIXED')),
    each_animal boolean NOT NULL DEFAULT true, heads int NOT NULL DEFAULT 0 CHECK (heads >= 0), most int CHECK (most > 0), field_id uuid, item_id uuid, feed_id uuid, feed_day numeric CHECK (feed_day > 0), carry_days int CHECK (carry_days BETWEEN 1 AND 700), milk_from date, meat_from date, wait_reason text, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, field_id) REFERENCES farm.field (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id), FOREIGN KEY (company_id, feed_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE farm.animal (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    tag text NOT NULL CHECK (btrim(tag) <> ''), name text, herd_id uuid NOT NULL, sex text NOT NULL DEFAULT 'FEMALE' CHECK (sex IN ('FEMALE', 'MALE', 'CASTRATED')), breed text, born_on date, mother_id uuid, father_id uuid, father_text text, origin text NOT NULL DEFAULT 'BORN' CHECK (origin IN ('BORN', 'BOUGHT')), came_on date, came_from uuid, price numeric CHECK (price >= 0),
    state text NOT NULL DEFAULT 'HERE' CHECK (state IN ('HERE', 'SOLD', 'SLAUGHTERED', 'DEAD', 'LOST')), left_on date, left_to uuid, left_price numeric CHECK (left_price >= 0), left_why text, weight numeric CHECK (weight > 0), weighed_on date, bred_on date, bred_with text, pregnant boolean NOT NULL DEFAULT false, due_on date, last_birth date, milk_from date, meat_from date, wait_reason text, photo uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id), FOREIGN KEY (company_id, mother_id) REFERENCES farm.animal (company_id, id), FOREIGN KEY (company_id, father_id) REFERENCES farm.animal (company_id, id), FOREIGN KEY (company_id, came_from) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, left_to) REFERENCES contacts.contact (company_id, id),
    CHECK (mother_id <> id AND father_id <> id)
);
-- The life of an animal, or of a group where nobody counts single animals.
CREATE TABLE farm.event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, herd_id uuid NOT NULL, animal_id uuid, kind text NOT NULL CHECK (kind IN ('WEIGHT', 'BRED', 'PREGNANT', 'EMPTY', 'BIRTH', 'MOVED', 'CAME', 'LEFT', 'COUNT', 'NOTE')), day date NOT NULL, number numeric, text text, user_id uuid, made_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id), FOREIGN KEY (company_id, animal_id) REFERENCES farm.animal (company_id, id)
);
CREATE TABLE farm.treatment (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, animal_id uuid, herd_id uuid, product_id uuid NOT NULL, given_on date NOT NULL, days int NOT NULL DEFAULT 1 CHECK (days BETWEEN 1 AND 60), dose text, lot text, reason text, given_by text, vet_id uuid, milk_from date, meat_from date, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, animal_id) REFERENCES farm.animal (company_id, id), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id), FOREIGN KEY (company_id, product_id) REFERENCES farm.product (company_id, id), FOREIGN KEY (company_id, vet_id) REFERENCES contacts.contact (company_id, id),
    CHECK (num_nonnulls(animal_id, herd_id) = 1)
);
CREATE TABLE farm.task (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, title text NOT NULL CHECK (btrim(title) <> ''), kind text NOT NULL DEFAULT 'OTHER' CHECK (kind IN ('SOIL', 'SOW', 'FERTILISE', 'SPRAY', 'WATER', 'WEED', 'PRUNE', 'LOOK', 'HARVEST', 'FEED', 'CLEAN', 'CARE', 'REPAIR', 'OTHER')), state text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'DONE', 'CANCELLED')),
    planting_id uuid, field_id uuid, herd_id uuid, person_id uuid, due_on date NOT NULL, again_days int CHECK (again_days > 0), done_at timestamptz, hours numeric CHECK (hours >= 0), other_cost numeric CHECK (other_cost >= 0), weather text, result text, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, planting_id) REFERENCES farm.planting (company_id, id), FOREIGN KEY (company_id, field_id) REFERENCES farm.field (company_id, id), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id)
);
CREATE TABLE farm.task_line (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL,
    item_id uuid NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), lot text, UNIQUE (company_id, id), FOREIGN KEY (company_id, parent_id) REFERENCES farm.task (company_id, id) ON DELETE CASCADE, FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE farm.harvest (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, planting_id uuid NOT NULL, item_id uuid NOT NULL, day date NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), lost numeric NOT NULL DEFAULT 0 CHECK (lost >= 0), grade text, lot text NOT NULL, best_before date, person_id uuid, value numeric NOT NULL DEFAULT 0, key uuid NOT NULL DEFAULT gen_random_uuid(), note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), UNIQUE (company_id, key), FOREIGN KEY (company_id, planting_id) REFERENCES farm.planting (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE farm.gathered (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, herd_id uuid NOT NULL, item_id uuid NOT NULL, day date NOT NULL, quantity numeric NOT NULL CHECK (quantity >= 0), thrown numeric NOT NULL DEFAULT 0 CHECK (thrown >= 0), heads int NOT NULL DEFAULT 0, value numeric NOT NULL DEFAULT 0, person_id uuid, note text,
    UNIQUE (company_id, id), UNIQUE (company_id, number), CHECK (quantity + thrown > 0), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- What a planting, a group or a field cost. in_work is the part whose value still stands on the account of goods in work.
CREATE TABLE farm.cost (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, planting_id uuid, herd_id uuid, field_id uuid, task_id uuid, day date NOT NULL, kind text NOT NULL CHECK (kind IN ('GOODS', 'WORK', 'OTHER', 'OUT')), text text NOT NULL, item_id uuid, quantity numeric, lot text, amount numeric NOT NULL DEFAULT 0, in_work numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id), CHECK (num_nonnulls(planting_id, herd_id, field_id) = 1), FOREIGN KEY (company_id, planting_id) REFERENCES farm.planting (company_id, id), FOREIGN KEY (company_id, herd_id) REFERENCES farm.herd (company_id, id), FOREIGN KEY (company_id, field_id) REFERENCES farm.field (company_id, id), FOREIGN KEY (company_id, task_id) REFERENCES farm.task (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['field', 'crop', 'product', 'planting', 'herd', 'animal', 'treatment', 'task', 'harvest', 'gathered'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'farm.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'farm' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'farm.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'farm' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON farm.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX one_animal_a_tag ON farm.animal (company_id, lower(tag)) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_product_an_item ON farm.product (company_id, item_id) WHERE item_id IS NOT NULL AND archived_at IS NULL;
CREATE INDEX ON farm.planting (company_id, field_id);
CREATE INDEX ON farm.planting (company_id, crop_id);
CREATE INDEX ON farm.animal (company_id, herd_id) WHERE state = 'HERE';
CREATE INDEX ON farm.animal (company_id, mother_id);
CREATE INDEX ON farm.animal (company_id, father_id);
CREATE INDEX ON farm.event (company_id, animal_id, day);
CREATE INDEX ON farm.event (company_id, herd_id, day);
CREATE INDEX ON farm.treatment (company_id, animal_id);
CREATE INDEX ON farm.treatment (company_id, herd_id);
CREATE INDEX ON farm.task (company_id, due_on) WHERE state = 'PLANNED';
CREATE INDEX ON farm.task (company_id, planting_id);
CREATE INDEX ON farm.task (company_id, field_id);
CREATE INDEX ON farm.task (company_id, herd_id);
CREATE INDEX ON farm.harvest (company_id, planting_id);
CREATE INDEX ON farm.harvest (company_id, item_id, lower(lot));
CREATE INDEX ON farm.gathered (company_id, herd_id, day);
CREATE INDEX ON farm.cost (company_id, planting_id);
CREATE INDEX ON farm.cost (company_id, herd_id, day);
CREATE INDEX ON farm.cost (company_id, field_id);
