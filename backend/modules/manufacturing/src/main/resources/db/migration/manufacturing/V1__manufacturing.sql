CALL platform.open_module_schema('manufacturing');

CREATE TABLE manufacturing.settings (
    company_id   uuid PRIMARY KEY REFERENCES platform.company,
    -- Rent, power and the like, as a part of labour and machine cost.
    overhead     numeric NOT NULL DEFAULT 0 CHECK (overhead BETWEEN 0 AND 1000),
    -- When nobody started or paused the work, count the planned minutes.
    planned_time boolean NOT NULL DEFAULT true
);
CREATE TABLE manufacturing.scrap_reason (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE manufacturing.work_centre (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    labour_rate  numeric CHECK (labour_rate >= 0),
    machine_rate numeric CHECK (machine_rate >= 0),
    note         text,
    UNIQUE (company_id, id)
);

-- What one product is made of and how. Each edition stays as it is once it is in use.
CREATE TABLE manufacturing.material_list (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    item_id    uuid    NOT NULL,
    edition    integer NOT NULL CHECK (edition > 0),
    state      text    NOT NULL CHECK (state IN ('DRAFT', 'ACTIVE', 'OLD')),
    makes      numeric NOT NULL CHECK (makes > 0),
    starts_on  date,
    ends_on    date,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id, edition),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE manufacturing.material_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    waste      numeric CHECK (waste BETWEEN 0 AND 1000),
    step       integer CHECK (step > 0),
    taken      text    NOT NULL CHECK (taken IN ('AUTO', 'HAND')),
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.material_list (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE INDEX ON manufacturing.material_line (company_id, item_id);
CREATE TABLE manufacturing.material_step (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    parent_id     uuid    NOT NULL,
    position      integer NOT NULL,
    name          text    NOT NULL,
    centre_id     uuid,
    setup_minutes numeric NOT NULL CHECK (setup_minutes >= 0),
    run_minutes   numeric NOT NULL CHECK (run_minutes >= 0),
    instructions  text,
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.material_list (company_id, id),
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id)
);

CREATE TABLE manufacturing.production_order (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid    NOT NULL REFERENCES platform.company,
    number            text    NOT NULL,
    kind              text    NOT NULL CHECK (kind IN ('MAKE', 'REWORK')),
    state             text    NOT NULL CHECK (state IN ('PLANNED', 'RELEASED', 'DOING', 'DONE', 'CANCELLED')),
    item_id           uuid    NOT NULL,
    quantity          numeric NOT NULL CHECK (quantity > 0),
    list_id           uuid,
    warehouse_id      uuid    NOT NULL,
    urgent            boolean NOT NULL DEFAULT false,
    starts_on         date    NOT NULL,
    due_on            date    NOT NULL,
    order_number      text,
    lot               text,
    expires_on        date,
    note              text,
    made              numeric NOT NULL DEFAULT 0 CHECK (made >= 0),
    scrapped          numeric NOT NULL DEFAULT 0 CHECK (scrapped >= 0),
    done_on           date,
    planned_materials numeric NOT NULL DEFAULT 0,
    planned_work      numeric NOT NULL DEFAULT 0,
    planned_overhead  numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (due_on >= starts_on),
    CHECK (made + scrapped <= quantity),
    CHECK ((kind = 'MAKE') = (list_id IS NOT NULL)),
    CHECK ((state = 'DONE') = (done_on IS NOT NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, list_id) REFERENCES manufacturing.material_list (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id)
);
-- The order's own copy of the materials, in each item's own unit.
CREATE TABLE manufacturing.order_material (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity >= 0),
    used       numeric NOT NULL DEFAULT 0 CHECK (used >= 0),
    step       integer NOT NULL CHECK (step > 0),
    taken      text    NOT NULL CHECK (taken IN ('AUTO', 'HAND')),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON manufacturing.order_material (company_id, item_id);
-- One step of one order, copied from the list when the order is released.
CREATE TABLE manufacturing.work_order (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL,
    order_id      uuid    NOT NULL,
    step          integer NOT NULL CHECK (step > 0),
    centre_id     uuid,
    state         text    NOT NULL CHECK (state IN ('WAITING', 'READY', 'DOING', 'PAUSED', 'DONE', 'CANCELLED')),
    good          numeric NOT NULL DEFAULT 0 CHECK (good >= 0),
    scrapped      numeric NOT NULL DEFAULT 0 CHECK (scrapped >= 0),
    setup_minutes numeric NOT NULL,
    run_minutes   numeric NOT NULL,
    instructions  text,
    -- Which part of the planned cost of a piece is in it after this step.
    share         numeric NOT NULL CHECK (share BETWEEN 0 AND 1),
    UNIQUE (company_id, id),
    UNIQUE (company_id, order_id, step),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id)
);
CREATE TABLE manufacturing.work_time (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    work_order_id uuid        NOT NULL,
    user_id       uuid        NOT NULL REFERENCES platform.app_user,
    started_at    timestamptz NOT NULL,
    ended_at      timestamptz CHECK (ended_at >= started_at),
    FOREIGN KEY (company_id, work_order_id) REFERENCES manufacturing.work_order (company_id, id)
);
CREATE UNIQUE INDEX one_running_job_each ON manufacturing.work_time (company_id, user_id) WHERE ended_at IS NULL;
CREATE INDEX ON manufacturing.work_time (company_id, work_order_id);

-- Cost put in = materials + work - what came back. It leaves as products or as scrap. The rest is unfinished work.
CREATE TABLE manufacturing.output (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    order_id   uuid        NOT NULL,
    quantity   numeric     NOT NULL CHECK (quantity >= 0),
    value      numeric     NOT NULL,
    lots       text[]      NOT NULL DEFAULT '{}',
    date       date        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    user_id    uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    CHECK (quantity > 0 OR value <> 0),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id)
);
CREATE TABLE manufacturing.issue (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid        NOT NULL REFERENCES platform.company,
    order_id         uuid        NOT NULL,
    material_id      uuid        NOT NULL,
    -- Set when the material was taken for exactly these products.
    output_id        uuid,
    item_id          uuid        NOT NULL,
    lot_id           uuid,
    lot_number       text,
    owner_contact_id uuid,
    quantity         numeric     NOT NULL CHECK (quantity <> 0),
    value            numeric     NOT NULL,
    date             date        NOT NULL,
    at               timestamptz NOT NULL DEFAULT now(),
    user_id          uuid REFERENCES platform.app_user,
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, material_id) REFERENCES manufacturing.order_material (company_id, id),
    FOREIGN KEY (company_id, output_id) REFERENCES manufacturing.output (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, lot_id) REFERENCES inventory.lot (company_id, id)
);
CREATE INDEX ON manufacturing.issue (company_id, lot_id);
CREATE TABLE manufacturing.work_cost (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    order_id      uuid        NOT NULL,
    work_order_id uuid        NOT NULL,
    kind          text        NOT NULL CHECK (kind IN ('LABOUR', 'MACHINE', 'OVERHEAD')),
    user_id       uuid REFERENCES platform.app_user,
    minutes       numeric CHECK (minutes >= 0),
    -- Money per hour, or percent for overhead.
    rate          numeric     NOT NULL,
    amount        numeric     NOT NULL CHECK (amount >= 0),
    planned       boolean     NOT NULL,
    date          date        NOT NULL,
    at            timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, work_order_id) REFERENCES manufacturing.work_order (company_id, id)
);
CREATE INDEX ON manufacturing.work_cost (company_id, work_order_id);
CREATE TABLE manufacturing.scrap (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    order_id      uuid        NOT NULL,
    work_order_id uuid,
    quantity      numeric     NOT NULL CHECK (quantity >= 0),
    share         numeric     NOT NULL,
    value         numeric     NOT NULL,
    reason_id     uuid,
    note          text,
    date          date        NOT NULL,
    at            timestamptz NOT NULL DEFAULT now(),
    user_id       uuid REFERENCES platform.app_user,
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, work_order_id) REFERENCES manufacturing.work_order (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES manufacturing.scrap_reason (company_id, id)
);

-- What to check, and when.
CREATE TABLE manufacturing.quality_plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid NOT NULL,
    moment     text NOT NULL CHECK (moment IN ('RECEIPT', 'STEP', 'END')),
    step       integer CHECK (step > 0),
    note       text,
    UNIQUE (company_id, id),
    CHECK ((moment = 'STEP') = (step IS NOT NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON manufacturing.quality_plan (company_id, item_id);
CREATE TABLE manufacturing.quality_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    question   text    NOT NULL,
    least      numeric,
    most       numeric,
    CHECK (most >= least),
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.quality_plan (company_id, id)
);
CREATE TABLE manufacturing.quality_check (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    number        text    NOT NULL,
    state         text    NOT NULL CHECK (state IN ('WAITING', 'DONE')),
    moment        text    NOT NULL CHECK (moment IN ('RECEIPT', 'STEP', 'END', 'STOCK')),
    plan_id       uuid,
    item_id       uuid    NOT NULL,
    warehouse_id  uuid    NOT NULL,
    quantity      numeric NOT NULL CHECK (quantity > 0),
    lots          text[]  NOT NULL DEFAULT '{}',
    source        text,
    order_id      uuid,
    work_order_id uuid,
    accepted      numeric CHECK (accepted >= 0),
    reworked      numeric CHECK (reworked >= 0),
    scrapped      numeric CHECK (scrapped >= 0),
    rework_id     uuid,
    reason_id     uuid,
    note          text,
    decided_by_id uuid REFERENCES platform.app_user,
    decided_on    date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (state = 'WAITING' OR accepted + reworked + scrapped = quantity),
    FOREIGN KEY (company_id, plan_id) REFERENCES manufacturing.quality_plan (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, warehouse_id) REFERENCES inventory.warehouse (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, work_order_id) REFERENCES manufacturing.work_order (company_id, id),
    FOREIGN KEY (company_id, rework_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES manufacturing.scrap_reason (company_id, id)
);
CREATE INDEX ON manufacturing.quality_check (company_id, work_order_id) WHERE state = 'WAITING';
CREATE TABLE manufacturing.quality_answer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    question   text    NOT NULL,
    least      numeric,
    most       numeric,
    measured   numeric,
    ok         boolean,
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.quality_check (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['scrap_reason', 'work_centre', 'material_list', 'production_order', 'work_order', 'quality_plan', 'quality_check'] LOOP
        CALL platform.make_record_table(('manufacturing.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['material_line', 'material_step', 'order_material', 'quality_question', 'quality_answer'] LOOP
        EXECUTE format('CREATE INDEX ON manufacturing.%I (company_id, parent_id)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['output', 'issue', 'work_cost', 'scrap'] LOOP
        EXECUTE format('CREATE INDEX ON manufacturing.%I (company_id, order_id)', name);
        EXECUTE format('CREATE INDEX ON manufacturing.%I (company_id, date)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['scrap_reason', 'work_centre', 'material_list', 'work_order', 'quality_plan'] LOOP
        EXECUTE format('CREATE INDEX ON manufacturing.%I USING gin (name platform.gin_trgm_ops)', name);
        EXECUTE format('CREATE INDEX ON manufacturing.%I (company_id, name)', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'manufacturing' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('manufacturing.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON manufacturing.production_order USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON manufacturing.production_order (company_id, item_id);
CREATE INDEX ON manufacturing.production_order (company_id, due_on) WHERE state IN ('PLANNED', 'RELEASED', 'DOING');
CREATE INDEX ON manufacturing.quality_check USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON manufacturing.quality_check (company_id, order_id);
CREATE INDEX ON manufacturing.work_order (company_id, centre_id) WHERE state IN ('READY', 'DOING', 'PAUSED');

CREATE VIEW manufacturing.order_cost WITH (security_invoker = true) AS
SELECT o.company_id, o.id AS order_id, m.value AS materials, w.labour, w.machine, w.overhead, p.value AS finished, s.value AS scrap,
       m.value + w.labour + w.machine + w.overhead - p.value - s.value AS unfinished
  FROM manufacturing.production_order o
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.issue i WHERE i.order_id = o.id) m
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount) FILTER (WHERE kind = 'LABOUR'), 0) AS labour, coalesce(sum(amount) FILTER (WHERE kind = 'MACHINE'), 0) AS machine,
                             coalesce(sum(amount) FILTER (WHERE kind = 'OVERHEAD'), 0) AS overhead FROM manufacturing.work_cost c WHERE c.order_id = o.id) w
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.output u WHERE u.order_id = o.id) p
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.scrap c WHERE c.order_id = o.id) s;
