CALL platform.open_module_schema('assets');

CREATE TABLE assets.settings (
    id                 uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id         uuid    NOT NULL UNIQUE REFERENCES platform.company,
    hourly_rate        numeric CHECK (hourly_rate >= 0),
    alert_user_id      uuid    REFERENCES platform.app_user,
    auto_depreciation  boolean NOT NULL DEFAULT true,
    repairs_account_id uuid,
    parts_contact_id   uuid,
    FOREIGN KEY (company_id, repairs_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, parts_contact_id) REFERENCES contacts.contact (company_id, id)
);

-- How assets of one kind lose value. The company enters its own rates: none are built in.
CREATE TABLE assets.category (
    id                      uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id              uuid NOT NULL REFERENCES platform.company,
    name                    text NOT NULL CHECK (btrim(name) <> ''),
    method                  text NOT NULL CHECK (method IN ('NONE', 'STRAIGHT', 'DECLINING', 'UNITS')),
    life_months             integer CHECK (life_months BETWEEN 1 AND 1200),
    rate_percent            numeric CHECK (rate_percent > 0 AND rate_percent <= 100),
    residual_percent        numeric NOT NULL DEFAULT 0 CHECK (residual_percent BETWEEN 0 AND 100),
    start_rule              text NOT NULL DEFAULT 'MONTH' CHECK (start_rule IN ('MONTH', 'DAYS')),
    asset_account_id        uuid,
    depreciation_account_id uuid,
    expense_account_id      uuid,
    note                    text,
    UNIQUE (company_id, id),
    CHECK (asset_account_id <> depreciation_account_id),
    FOREIGN KEY (company_id, asset_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, depreciation_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, expense_account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE assets.place (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    parent_id  uuid CHECK (parent_id <> id),
    branch_id  uuid,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.place (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);

-- The totals of cost and depreciation are kept here together with each value_change, so these checks hold for every asset at any time.
CREATE TABLE assets.asset (
    id                      uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id              uuid NOT NULL REFERENCES platform.company,
    number                  text NOT NULL,
    name                    text NOT NULL CHECK (btrim(name) <> ''),
    category_id             uuid NOT NULL,
    state                   text NOT NULL DEFAULT 'FREE' CHECK (state IN ('FREE', 'GIVEN', 'DISPOSED')),
    serial                  text,
    model                   text,
    parent_id               uuid CHECK (parent_id <> id),
    place_id                uuid,
    holder_id               uuid REFERENCES platform.app_user,
    holder_contact_id       uuid,
    condition               text CHECK (condition IN ('NEW', 'GOOD', 'WORN', 'DAMAGED')),
    missing_since           date,
    supplier_id             uuid,
    bought_on               date,
    warranty_until          date,
    warranty_terms          text,
    note                    text,
    value_from              text CHECK (value_from IN ('BILL', 'OPENING')),
    valued_on               date,
    cost                    numeric NOT NULL DEFAULT 0 CHECK (cost >= 0),
    residual                numeric NOT NULL DEFAULT 0,
    depreciated             numeric NOT NULL DEFAULT 0 CHECK (depreciated >= 0),
    book_value              numeric NOT NULL DEFAULT 0,
    method                  text CHECK (method IN ('NONE', 'STRAIGHT', 'DECLINING', 'UNITS')),
    start_rule              text CHECK (start_rule IN ('MONTH', 'DAYS')),
    depreciate_from         date,
    life_months             integer CHECK (life_months BETWEEN 1 AND 1200),
    rate_percent            numeric CHECK (rate_percent > 0 AND rate_percent <= 100),
    meter_id                uuid,
    life_units              numeric CHECK (life_units > 0),
    asset_account_id        uuid,
    depreciation_account_id uuid,
    expense_account_id      uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CONSTRAINT one_holder CHECK (holder_id IS NULL OR holder_contact_id IS NULL),
    CONSTRAINT disposed_has_no_holder CHECK (state <> 'DISPOSED' OR (holder_id IS NULL AND holder_contact_id IS NULL AND place_id IS NULL)),
    CONSTRAINT given_means_holder CHECK ((state = 'GIVEN') = (holder_id IS NOT NULL OR holder_contact_id IS NOT NULL)),
    CONSTRAINT part_goes_with_its_asset CHECK (parent_id IS NULL OR (holder_id IS NULL AND holder_contact_id IS NULL AND place_id IS NULL)),
    CONSTRAINT residual_within_cost CHECK (residual BETWEEN 0 AND cost),
    CONSTRAINT never_below_residual CHECK (depreciated <= cost - residual),
    CONSTRAINT book_value_adds_up CHECK (book_value = cost - depreciated),
    FOREIGN KEY (company_id, category_id) REFERENCES assets.category (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, place_id) REFERENCES assets.place (company_id, id),
    FOREIGN KEY (company_id, holder_contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, asset_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, depreciation_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, expense_account_id) REFERENCES accounting.account (company_id, id)
);

-- Who has an asset and where it is. The line without an end is how it is now.
CREATE TABLE assets.assignment (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid NOT NULL REFERENCES platform.company,
    name              text NOT NULL,
    asset_id          uuid NOT NULL,
    kind              text NOT NULL CHECK (kind IN ('START', 'GIVE', 'RETURN', 'MOVE', 'COUNT')),
    place_id          uuid,
    holder_id         uuid REFERENCES platform.app_user,
    holder_contact_id uuid,
    started_at        timestamptz NOT NULL DEFAULT now(),
    ended_at          timestamptz,
    due_back_on       date,
    condition         text CHECK (condition IN ('NEW', 'GOOD', 'WORN', 'DAMAGED')),
    note              text,
    signed_by         text,
    signature         bytea CHECK (length(signature) <= 200000),
    CHECK (holder_id IS NULL OR holder_contact_id IS NULL),
    CHECK (ended_at >= started_at),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, place_id) REFERENCES assets.place (company_id, id),
    FOREIGN KEY (company_id, holder_contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE UNIQUE INDEX one_holder_and_place_at_a_time ON assets.assignment (company_id, asset_id) WHERE ended_at IS NULL;

-- Everything that ever changed the value of an asset. An undone line stays, with the entry that took it back.
CREATE TABLE assets.value_change (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    asset_id      uuid    NOT NULL,
    kind          text    NOT NULL CHECK (kind IN ('PURCHASE', 'OPENING', 'DEPRECIATION', 'DISPOSAL')),
    date          date    NOT NULL,
    month         date    CHECK (month = date_trunc('month', month)),
    cost          numeric NOT NULL DEFAULT 0,
    depreciation  numeric NOT NULL DEFAULT 0,
    about         text    NOT NULL,
    bill_line_id  uuid,
    bill_id       uuid,
    entry_id      uuid,
    undone_on     date,
    undo_entry_id uuid,
    created_by    uuid    REFERENCES platform.app_user,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CHECK ((kind = 'DEPRECIATION') = (month IS NOT NULL)),
    CHECK (kind <> 'DEPRECIATION' OR (cost = 0 AND depreciation >= 0)),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, undo_entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE UNIQUE INDEX one_depreciation_a_month ON assets.value_change (company_id, asset_id, month) WHERE undone_on IS NULL AND kind = 'DEPRECIATION';
CREATE UNIQUE INDEX one_start_value ON assets.value_change (company_id, asset_id) WHERE undone_on IS NULL AND kind IN ('PURCHASE', 'OPENING');

CREATE TABLE assets.disposal (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL,
    asset_id   uuid NOT NULL,
    kind       text NOT NULL CHECK (kind IN ('SOLD', 'SCRAPPED', 'LOST', 'GIVEN_AWAY')),
    state      text NOT NULL DEFAULT 'DONE' CHECK (state IN ('DONE', 'UNDONE')),
    date       date NOT NULL,
    buyer_id   uuid,
    amount     numeric NOT NULL DEFAULT 0 CHECK (amount >= 0),
    book_value numeric NOT NULL DEFAULT 0,
    gain       numeric NOT NULL DEFAULT 0,
    residual   numeric NOT NULL DEFAULT 0,
    account_id uuid,
    entry_id   uuid,
    reason     text,
    CHECK (gain = amount - book_value),
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, buyer_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE UNIQUE INDEX disposed_once ON assets.disposal (company_id, asset_id) WHERE state = 'DONE';

-- total keeps counting when the meter itself starts again after a reset.
CREATE TABLE assets.meter (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    asset_id   uuid NOT NULL,
    unit       text NOT NULL CHECK (btrim(unit) <> ''),
    reading    numeric NOT NULL DEFAULT 0 CHECK (reading >= 0),
    total      numeric NOT NULL DEFAULT 0 CHECK (total >= 0),
    read_on    date,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);
ALTER TABLE assets.asset ADD FOREIGN KEY (company_id, meter_id) REFERENCES assets.meter (company_id, id);
CREATE TABLE assets.meter_reading (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    meter_id   uuid    NOT NULL,
    read_on    date    NOT NULL,
    value      numeric NOT NULL CHECK (value >= 0),
    total      numeric NOT NULL CHECK (total >= 0),
    reset      text    CHECK (reset IN ('RESTARTED', 'MISTAKE')),
    reason     text,
    created_by uuid    REFERENCES platform.app_user,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT reset_has_a_reason CHECK (reset IS NULL OR btrim(reason) <> ''),
    FOREIGN KEY (company_id, meter_id) REFERENCES assets.meter (company_id, id)
);

CREATE TABLE assets.checklist (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE assets.checklist_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    needed     boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.checklist (company_id, id) ON DELETE CASCADE
);

-- round counts the times this work came due. Each round can have one work order.
CREATE TABLE assets.plan (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    asset_id     uuid    NOT NULL,
    due_by       text    NOT NULL CHECK (due_by IN ('DATE', 'METER', 'EITHER')),
    every        integer CHECK (every BETWEEN 1 AND 1000),
    every_unit   text    CHECK (every_unit IN ('DAY', 'WEEK', 'MONTH', 'YEAR')),
    next_on      date,
    days_before  integer NOT NULL DEFAULT 0 CHECK (days_before BETWEEN 0 AND 365),
    meter_id     uuid,
    every_use    numeric CHECK (every_use > 0),
    next_at      numeric CHECK (next_at >= 0),
    count_from   text    NOT NULL DEFAULT 'DONE' CHECK (count_from IN ('DONE', 'FIXED')),
    checklist_id uuid,
    assignee_id  uuid    REFERENCES platform.app_user,
    priority     text    NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    instructions text,
    round        integer NOT NULL DEFAULT 1 CHECK (round > 0),
    UNIQUE (company_id, id),
    CHECK (due_by = 'METER' OR (every IS NOT NULL AND every_unit IS NOT NULL AND next_on IS NOT NULL)),
    CHECK (due_by = 'DATE' OR (meter_id IS NOT NULL AND every_use IS NOT NULL AND next_at IS NOT NULL)),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, meter_id) REFERENCES assets.meter (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES assets.checklist (company_id, id)
);

CREATE TABLE assets.request (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    title       text    NOT NULL CHECK (btrim(title) <> ''),
    asset_id    uuid    NOT NULL,
    priority    text    NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    stopped     boolean NOT NULL DEFAULT false,
    state       text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'TAKEN', 'ORDERED', 'DONE', 'REFUSED')),
    detail      text,
    reported_at timestamptz NOT NULL DEFAULT now(),
    taken_by_id uuid    REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);

CREATE TABLE assets.work_order (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL,
    title          text    NOT NULL CHECK (btrim(title) <> ''),
    asset_id       uuid    NOT NULL,
    kind           text    NOT NULL CHECK (kind IN ('REPAIR', 'PLANNED', 'OTHER')),
    state          text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'STARTED', 'DONE', 'CANCELLED')),
    priority       text    NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    due_on         date,
    assignee_id    uuid    REFERENCES platform.app_user,
    instructions   text,
    checklist_id   uuid,
    request_id     uuid,
    plan_id        uuid,
    round          integer,
    warranty       text    CHECK (warranty IN ('CLAIM', 'PAID')),
    warranty_note  text,
    started_at     timestamptz,
    finished_on    date,
    downtime_hours numeric CHECK (downtime_hours >= 0),
    result         text,
    warehouse_id   uuid,
    delivery_type  text,
    delivery_id    uuid,
    labour_rate    numeric CHECK (labour_rate >= 0),
    labour_hours   numeric NOT NULL DEFAULT 0,
    labour_cost    numeric NOT NULL DEFAULT 0,
    parts_cost     numeric NOT NULL DEFAULT 0,
    outside_cost   numeric NOT NULL DEFAULT 0,
    total_cost     numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CONSTRAINT one_order_for_each_time_it_is_due UNIQUE (company_id, plan_id, round),
    CHECK ((plan_id IS NULL) = (round IS NULL)),
    CONSTRAINT cost_adds_up CHECK (total_cost = labour_cost + parts_cost + outside_cost),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, request_id) REFERENCES assets.request (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES assets.plan (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES assets.checklist (company_id, id)
);
CREATE UNIQUE INDEX one_order_for_a_breakdown ON assets.work_order (company_id, request_id) WHERE state <> 'CANCELLED';
CREATE TABLE assets.work_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL,
    needed     boolean NOT NULL DEFAULT false,
    done       boolean NOT NULL DEFAULT false,
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.work_order (company_id, id) ON DELETE CASCADE
);
CREATE TABLE assets.work_labour (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person_id  uuid    REFERENCES platform.app_user,
    date       date,
    hours      numeric NOT NULL CHECK (hours > 0),
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.work_order (company_id, id) ON DELETE CASCADE
);
CREATE TABLE assets.work_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.work_order (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE assets.work_cost (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    description text    NOT NULL,
    supplier_id uuid,
    amount      numeric NOT NULL CHECK (amount > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.work_order (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id)
);

CREATE TABLE assets.audit (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    place_id     uuid    NOT NULL,
    places_below boolean NOT NULL DEFAULT false,
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')),
    date         date    NOT NULL,
    finished_at  timestamptz,
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, place_id) REFERENCES assets.place (company_id, id)
);
CREATE TABLE assets.audit_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    audit_id   uuid    NOT NULL,
    asset_id   uuid    NOT NULL,
    expected   boolean NOT NULL,
    found_at   timestamptz,
    found_by   uuid    REFERENCES platform.app_user,
    corrected  boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, audit_id, asset_id),
    CHECK (expected OR found_at IS NOT NULL),
    FOREIGN KEY (company_id, audit_id) REFERENCES assets.audit (company_id, id),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);

-- One message about each thing, also when the daily work runs twice.
CREATE TABLE assets.reminder (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    record_id  uuid NOT NULL,
    kind       text NOT NULL,
    due_on     date NOT NULL,
    UNIQUE (company_id, record_id, kind, due_on)
);

-- The last defence, for code that forgets to ask first.
CREATE FUNCTION assets.refuse_disposed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT state FROM assets.asset WHERE id = NEW.asset_id) = 'DISPOSED' THEN
        RAISE EXCEPTION 'a disposed asset cannot be assigned or depreciated';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER refuse_disposed BEFORE INSERT ON assets.assignment FOR EACH ROW EXECUTE FUNCTION assets.refuse_disposed();
CREATE TRIGGER refuse_disposed BEFORE INSERT ON assets.value_change FOR EACH ROW WHEN (NEW.kind = 'DEPRECIATION') EXECUTE FUNCTION assets.refuse_disposed();

CREATE FUNCTION assets.never_back() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE last record;
BEGIN
    SELECT reading, total, read_on INTO last FROM assets.meter WHERE id = NEW.meter_id FOR UPDATE;
    IF last.read_on IS NOT NULL AND (NEW.read_on < last.read_on OR (NEW.reset IS NULL AND (NEW.value < last.reading OR NEW.total < last.total))
            OR (NEW.reset = 'RESTARTED' AND NEW.total < last.total)) THEN
        RAISE EXCEPTION 'a meter cannot go backwards without a recorded reset';
    END IF;
    UPDATE assets.meter SET reading = NEW.value, total = NEW.total, read_on = NEW.read_on WHERE id = NEW.meter_id;
    RETURN NEW;
END $$;
CREATE TRIGGER never_back BEFORE INSERT ON assets.meter_reading FOR EACH ROW EXECUTE FUNCTION assets.never_back();

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['category', 'place', 'asset', 'assignment', 'disposal', 'meter', 'checklist', 'plan', 'request', 'work_order', 'audit'] LOOP
        CALL platform.make_record_table(('assets.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'assets' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('assets.' || name)::regclass);
    END LOOP;
END $$;
-- What was read or posted stays. A mistake is corrected with a new line.
REVOKE DELETE ON assets.assignment, assets.value_change, assets.meter_reading, assets.disposal FROM modulyard_app;
REVOKE UPDATE ON assets.meter_reading FROM modulyard_app;

CREATE INDEX ON assets.place (company_id, parent_id);
CREATE INDEX ON assets.asset (company_id, category_id);
CREATE INDEX ON assets.asset (company_id, parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX ON assets.asset (company_id, place_id);
CREATE INDEX ON assets.asset (company_id, holder_id) WHERE holder_id IS NOT NULL;
CREATE INDEX ON assets.asset (company_id, warranty_until) WHERE warranty_until IS NOT NULL;
CREATE INDEX ON assets.asset (company_id, lower(serial)) WHERE serial IS NOT NULL;
CREATE INDEX ON assets.assignment (company_id, asset_id, started_at);
CREATE INDEX ON assets.value_change (company_id, asset_id, date);
CREATE INDEX ON assets.value_change (company_id, bill_line_id) WHERE bill_line_id IS NOT NULL;
CREATE INDEX ON assets.meter (company_id, asset_id);
CREATE INDEX ON assets.meter_reading (company_id, meter_id, read_on);
CREATE INDEX ON assets.checklist_line (company_id, parent_id);
CREATE INDEX ON assets.plan (company_id, asset_id);
CREATE INDEX ON assets.plan (company_id, next_on);
CREATE INDEX ON assets.plan (company_id, meter_id) WHERE meter_id IS NOT NULL;
CREATE INDEX ON assets.request (company_id, asset_id);
CREATE INDEX ON assets.request (company_id, state, reported_at);
CREATE INDEX ON assets.work_order (company_id, asset_id);
CREATE INDEX ON assets.work_order (company_id, state, due_on);
CREATE INDEX ON assets.work_order (company_id, finished_on);
CREATE INDEX ON assets.work_order (company_id, delivery_id) WHERE delivery_id IS NOT NULL;
CREATE INDEX ON assets.work_check (company_id, parent_id);
CREATE INDEX ON assets.work_labour (company_id, parent_id);
CREATE INDEX ON assets.work_part (company_id, parent_id);
CREATE INDEX ON assets.work_cost (company_id, parent_id);
CREATE INDEX ON assets.audit_line (company_id, audit_id);
CREATE INDEX ON assets.asset USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON assets.asset USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON assets.asset USING gin (serial platform.gin_trgm_ops);
CREATE INDEX ON assets.request USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON assets.request USING gin (title platform.gin_trgm_ops);
CREATE INDEX ON assets.work_order USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON assets.work_order USING gin (title platform.gin_trgm_ops);
