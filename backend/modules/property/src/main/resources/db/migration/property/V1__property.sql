CALL platform.open_module_schema('property');
-- Lets one constraint compare both the unit and the days.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;

CREATE TABLE property.settings (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    due_days integer NOT NULL DEFAULT 7 CHECK (due_days BETWEEN 0 AND 365),
    days_ahead integer NOT NULL DEFAULT 7 CHECK (days_ahead BETWEEN 0 AND 60),
    automatic boolean NOT NULL DEFAULT false,
    email_bills boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id),
    UNIQUE (company_id)
);
CREATE TABLE property.property (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    kind text NOT NULL CHECK (kind IN ('HOMES', 'OFFICES', 'MARKET', 'MIXED', 'LAND')),
    address text,
    city text,
    note text,
    UNIQUE (company_id, id)
);
CREATE TABLE property.building (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    floors integer CHECK (floors BETWEEN 0 AND 300),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id)
);
CREATE TABLE property.unit (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    building_id uuid,
    name text NOT NULL CHECK (btrim(name) <> ''),
    floor text,
    kind text NOT NULL CHECK (kind IN ('HOME', 'SHOP', 'OFFICE', 'PARKING', 'STORE', 'SHARED')),
    size numeric CHECK (size > 0),
    rooms integer CHECK (rooms BETWEEN 0 AND 1000),
    rent numeric CHECK (rent >= 0),
    about text,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, building_id) REFERENCES property.building (company_id, id)
);
CREATE TABLE property.unit_owner (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    contact_id uuid NOT NULL,
    share numeric NOT NULL CHECK (share > 0 AND share <= 100),
    since date,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.unit (company_id, id) ON DELETE CASCADE
);
CREATE TABLE property.resident (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    unit_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    name text NOT NULL,
    role text NOT NULL CHECK (role IN ('TENANT', 'OWNER', 'FAMILY', 'STAFF')),
    people integer NOT NULL DEFAULT 1 CHECK (people BETWEEN 1 AND 1000),
    starts_on date NOT NULL,
    ends_on date,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    CHECK (ends_on >= starts_on)
);
CREATE TABLE property.enquiry (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid,
    unit_id uuid,
    contact_id uuid,
    name text NOT NULL CHECK (btrim(name) <> ''),
    phone text,
    email text,
    wants text,
    visit_on date,
    state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'VISIT', 'OFFERED', 'WON', 'LOST')),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE property.lease (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    contact_id uuid NOT NULL,
    unit_id uuid NOT NULL,
    tax_group_id uuid,
    number text NOT NULL,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'NOTICE', 'ENDED', 'CANCELLED')),
    starts_on date NOT NULL,
    ends_on date,
    -- Set by a notice or an early end. It counts instead of ends_on.
    last_on date,
    bill_from date NOT NULL,
    months text NOT NULL DEFAULT '1' CHECK (months IN ('1', '3', '6', '12')),
    first_of_month boolean NOT NULL DEFAULT false,
    rent numeric NOT NULL CHECK (rent >= 0),
    increase numeric NOT NULL DEFAULT 0 CHECK (increase BETWEEN 0 AND 100),
    deposit numeric NOT NULL DEFAULT 0 CHECK (deposit >= 0),
    notice_days integer NOT NULL DEFAULT 30 CHECK (notice_days BETWEEN 0 AND 730),
    notice_on date,
    pays_shared boolean NOT NULL DEFAULT true,
    end_reason text,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    CHECK (last_on >= starts_on),
    CHECK (state NOT IN ('NOTICE', 'ENDED') OR last_on IS NOT NULL),
    CONSTRAINT one_lease_at_a_time EXCLUDE USING gist (company_id WITH =, unit_id WITH =, daterange(starts_on, coalesce(last_on, ends_on), '[]') WITH &&) WHERE (state IN ('ACTIVE', 'NOTICE', 'ENDED'))
);
CREATE TABLE property.lease_fee (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    tax_group_id uuid,
    text text NOT NULL CHECK (btrim(text) <> ''),
    amount numeric NOT NULL CHECK (amount > 0),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.lease (company_id, id) ON DELETE CASCADE
);
-- What the rent was from which day on. Rows are only added.
CREATE TABLE property.lease_rent (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    lease_id uuid NOT NULL,
    from_date date NOT NULL,
    rent numeric NOT NULL CHECK (rent >= 0),
    kind text NOT NULL CHECK (kind IN ('START', 'YEARLY', 'AGREED')),
    reason text,
    made_at timestamptz NOT NULL DEFAULT now(),
    made_by uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    UNIQUE (company_id, lease_id, from_date),
    CHECK (kind <> 'AGREED' OR btrim(reason) <> '')
);
CREATE TABLE property.rule (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    by text NOT NULL CHECK (by IN ('UNIT', 'SIZE', 'PERSON', 'METER')),
    meter_kind text CHECK (meter_kind IN ('ELECTRICITY', 'GAS', 'WATER', 'HEAT')),
    empty_pays boolean NOT NULL DEFAULT true,
    note text,
    UNIQUE (company_id, id),
    CHECK (by <> 'METER' OR meter_kind IS NOT NULL)
);
CREATE TABLE property.rule_weight (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    unit_id uuid NOT NULL,
    weight numeric NOT NULL CHECK (weight >= 0),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.rule (company_id, id) ON DELETE CASCADE
);
CREATE TABLE property.tariff (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    tax_group_id uuid,
    name text NOT NULL CHECK (btrim(name) <> ''),
    kind text NOT NULL CHECK (kind IN ('ELECTRICITY', 'GAS', 'WATER', 'HEAT')),
    measure text NOT NULL,
    fixed numeric NOT NULL DEFAULT 0 CHECK (fixed >= 0),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE property.tariff_step (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    up_to numeric CHECK (up_to > 0),
    price numeric NOT NULL CHECK (price >= 0),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.tariff (company_id, id) ON DELETE CASCADE
);
CREATE TABLE property.meter (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    unit_id uuid,
    tariff_id uuid NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    start_value numeric NOT NULL DEFAULT 0 CHECK (start_value >= 0),
    start_date date NOT NULL,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, tariff_id) REFERENCES property.tariff (company_id, id)
);
CREATE TABLE property.reading (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    meter_id uuid NOT NULL,
    name text NOT NULL,
    date date NOT NULL,
    value numeric NOT NULL CHECK (value >= 0),
    -- The meter was replaced, so it counts from this value on.
    restart_value numeric CHECK (restart_value >= 0),
    used numeric NOT NULL CHECK (used >= 0),
    state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CHARGED')),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, meter_id) REFERENCES property.meter (company_id, id),
    UNIQUE (company_id, meter_id, date)
);
CREATE TABLE property.cost (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    building_id uuid,
    rule_id uuid NOT NULL,
    bill_id uuid,
    number text NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    from_date date NOT NULL,
    to_date date NOT NULL,
    amount numeric NOT NULL CHECK (amount > 0),
    receipt text,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'APPROVED', 'SHARED', 'CANCELLED')),
    approved_by uuid REFERENCES platform.app_user,
    approved_at timestamptz,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, building_id) REFERENCES property.building (company_id, id),
    FOREIGN KEY (company_id, rule_id) REFERENCES property.rule (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id),
    UNIQUE (company_id, number),
    CHECK (to_date >= from_date),
    CHECK (state NOT IN ('APPROVED', 'SHARED') OR approved_at IS NOT NULL)
);
CREATE TABLE property.checklist (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE property.inspection (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    lease_id uuid NOT NULL,
    checklist_id uuid,
    name text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('IN', 'OUT')),
    date date NOT NULL,
    person text,
    state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, checklist_id) REFERENCES property.checklist (company_id, id)
);
CREATE TABLE property.checklist_point (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    room text,
    text text NOT NULL CHECK (btrim(text) <> ''),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.checklist (company_id, id) ON DELETE CASCADE
);
CREATE TABLE property.inspection_point (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    parent_id uuid NOT NULL,
    position integer NOT NULL,
    room text,
    text text NOT NULL CHECK (btrim(text) <> ''),
    condition text CHECK (condition IN ('GOOD', 'WORN', 'BAD', 'MISSING')),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.inspection (company_id, id) ON DELETE CASCADE
);
-- Everything somebody has to pay, one row for each reason. Rows are never changed: a correction is another row.
CREATE TABLE property.charge (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    unit_id uuid,
    lease_id uuid,
    contact_id uuid NOT NULL,
    tax_group_id uuid,
    reading_id uuid,
    cost_id uuid,
    undoes_id uuid,
    invoice_id uuid,
    kind text NOT NULL CHECK (kind IN ('RENT', 'FEE', 'UTILITY', 'SHARED', 'OTHER')),
    text text NOT NULL,
    from_date date NOT NULL,
    to_date date NOT NULL,
    amount numeric NOT NULL,
    steps jsonb NOT NULL DEFAULT '[]',
    reason text,
    correction boolean NOT NULL DEFAULT false,
    made_at timestamptz NOT NULL DEFAULT now(),
    made_by uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, reading_id) REFERENCES property.reading (company_id, id),
    FOREIGN KEY (company_id, cost_id) REFERENCES property.cost (company_id, id),
    FOREIGN KEY (company_id, undoes_id) REFERENCES property.charge (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id),
    UNIQUE (company_id, undoes_id),
    CHECK (to_date >= from_date),
    CHECK (undoes_id IS NULL AND NOT correction AND kind <> 'OTHER' OR btrim(reason) <> ''),
    CHECK (kind <> 'RENT' OR lease_id IS NOT NULL)
);
-- The same month is never charged twice.
CREATE UNIQUE INDEX once_a_period ON property.charge (company_id, lease_id, kind, text, from_date) WHERE kind IN ('RENT', 'FEE') AND NOT correction AND undoes_id IS NULL;
-- How a shared cost was divided. The parts add up exactly to the cost.
CREATE TABLE property.cost_share (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    cost_id uuid NOT NULL,
    unit_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    charge_id uuid NOT NULL,
    weight numeric NOT NULL,
    amount numeric NOT NULL CHECK (amount >= 0),
    round integer NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, cost_id) REFERENCES property.cost (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, charge_id) REFERENCES property.charge (company_id, id)
);
CREATE TABLE property.deposit_entry (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    lease_id uuid NOT NULL,
    cash_entry_id uuid,
    entry_id uuid,
    kind text NOT NULL CHECK (kind IN ('RECEIVED', 'RETURNED', 'KEPT')),
    amount numeric NOT NULL CHECK (amount > 0),
    date date NOT NULL,
    reason text,
    made_at timestamptz NOT NULL DEFAULT now(),
    made_by uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, cash_entry_id) REFERENCES accounting.cash_entry (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    CHECK (kind <> 'KEPT' OR btrim(reason) <> ''),
    CHECK ((kind = 'KEPT') = (entry_id IS NOT NULL)),
    CHECK ((kind = 'KEPT') = (cash_entry_id IS NULL))
);
CREATE TABLE property.payment (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    lease_id uuid,
    receipt_id uuid NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id),
    UNIQUE (company_id, receipt_id)
);
CREATE TABLE property.repair (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    unit_id uuid,
    contact_id uuid,
    supplier_id uuid,
    number text NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    about text,
    urgent text NOT NULL DEFAULT 'NORMAL' CHECK (urgent IN ('LOW', 'NORMAL', 'HIGH', 'DANGER')),
    state text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'PLANNED', 'WORKING', 'DONE', 'CANCELLED')),
    reported_on date NOT NULL,
    planned_on date,
    done_on date,
    assignee_id uuid REFERENCES platform.app_user,
    cost numeric CHECK (cost >= 0),
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id),
    UNIQUE (company_id, number)
);
CREATE TABLE property.picture (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    repair_id uuid,
    inspection_id uuid,
    reading_id uuid,
    cost_id uuid,
    about text,
    content_type text NOT NULL,
    size integer NOT NULL,
    made_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, repair_id) REFERENCES property.repair (company_id, id),
    FOREIGN KEY (company_id, inspection_id) REFERENCES property.inspection (company_id, id),
    FOREIGN KEY (company_id, reading_id) REFERENCES property.reading (company_id, id),
    FOREIGN KEY (company_id, cost_id) REFERENCES property.cost (company_id, id),
    CHECK (num_nonnulls(repair_id, inspection_id, reading_id, cost_id) = 1)
);
CREATE TABLE property.notice (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    building_id uuid,
    name text NOT NULL CHECK (btrim(name) <> ''),
    body text NOT NULL,
    audience text NOT NULL DEFAULT 'ALL' CHECK (audience IN ('ALL', 'TENANTS', 'OWNERS')),
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT')),
    sent_at timestamptz,
    reached integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, building_id) REFERENCES property.building (company_id, id)
);
CREATE TABLE property.notice_person (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    notice_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    email text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, notice_id) REFERENCES property.notice (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    UNIQUE (company_id, notice_id, contact_id)
);
CREATE TABLE property.visitor (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    unit_id uuid NOT NULL,
    name text NOT NULL CHECK (btrim(name) <> ''),
    phone text,
    vehicle text,
    people integer NOT NULL DEFAULT 1 CHECK (people BETWEEN 1 AND 500),
    why text,
    expected_on date NOT NULL,
    state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'APPROVED', 'REFUSED', 'INSIDE', 'LEFT')),
    approved_by text,
    came_at timestamptz,
    left_at timestamptz,
    note text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    CHECK (state NOT IN ('APPROVED', 'INSIDE', 'LEFT') OR btrim(approved_by) <> '')
);

-- ---- rules that hold whatever the app does

-- Checked at the end of a save, when all owners of a unit are written.
CREATE FUNCTION property.check_owners() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE total numeric;
BEGIN
    SELECT sum(share) INTO total FROM property.unit_owner WHERE parent_id = coalesce(NEW.parent_id, OLD.parent_id);
    IF total <> 100 THEN RAISE EXCEPTION 'The shares of the owners have to add up to 100.'; END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER check_owners AFTER INSERT OR UPDATE OR DELETE ON property.unit_owner DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION property.check_owners();

CREATE FUNCTION property.check_shares() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE whole numeric; divided numeric;
BEGIN
    SELECT amount INTO whole FROM property.cost WHERE id = NEW.cost_id;
    SELECT sum(amount) INTO divided FROM property.cost_share WHERE cost_id = NEW.cost_id AND round = NEW.round;
    IF whole <> divided THEN RAISE EXCEPTION 'The parts of a cost have to add up to the cost.'; END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER check_shares AFTER INSERT ON property.cost_share DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION property.check_shares();

CREATE FUNCTION property.deposit_held(lease uuid) RETURNS numeric LANGUAGE sql VOLATILE AS $$
    SELECT coalesce(sum(CASE kind WHEN 'RECEIVED' THEN amount ELSE -amount END), 0) FROM property.deposit_entry WHERE lease_id = lease;
$$;
CREATE FUNCTION property.check_deposit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM property.lease WHERE id = NEW.lease_id FOR NO KEY UPDATE;
    IF NEW.kind <> 'RECEIVED' AND property.deposit_held(NEW.lease_id) < NEW.amount THEN RAISE EXCEPTION 'More than the deposit that is held.'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_deposit BEFORE INSERT ON property.deposit_entry FOR EACH ROW EXECUTE FUNCTION property.check_deposit();

CREATE FUNCTION property.check_charge() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.invoice_id IS NOT NULL OR to_jsonb(NEW) - 'invoice_id' <> to_jsonb(OLD) - 'invoice_id' THEN RAISE EXCEPTION 'A charge is never changed.'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_charge BEFORE UPDATE ON property.charge FOR EACH ROW EXECUTE FUNCTION property.check_charge();

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['property', 'building', 'unit', 'resident', 'enquiry', 'lease', 'rule', 'tariff', 'meter', 'reading', 'cost', 'inspection', 'checklist', 'repair', 'notice', 'visitor'] LOOP
        CALL platform.make_record_table(('property.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'property' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('property.' || name)::regclass);
    END LOOP;
END $$;
REVOKE UPDATE, DELETE ON property.deposit_entry, property.lease_rent, property.cost_share, property.notice_person, property.picture FROM modulyard_app;
REVOKE DELETE ON property.charge, property.payment FROM modulyard_app;

CREATE INDEX ON property.building (company_id, property_id);
CREATE INDEX ON property.unit (company_id, property_id);
CREATE INDEX ON property.unit (company_id, building_id);
CREATE INDEX ON property.unit_owner (company_id, parent_id);
CREATE INDEX ON property.unit_owner (company_id, contact_id);
CREATE INDEX ON property.resident (company_id, unit_id);
CREATE INDEX ON property.resident (company_id, contact_id);
CREATE INDEX ON property.enquiry (company_id, property_id);
CREATE INDEX ON property.enquiry (company_id, unit_id);
CREATE INDEX ON property.enquiry (company_id, contact_id);
CREATE INDEX ON property.lease (company_id, contact_id);
CREATE INDEX ON property.lease (company_id, unit_id);
CREATE INDEX ON property.lease (company_id, tax_group_id);
CREATE INDEX ON property.lease_fee (company_id, parent_id);
CREATE INDEX ON property.lease_fee (company_id, tax_group_id);
CREATE INDEX ON property.lease_rent (company_id, lease_id);
CREATE INDEX ON property.rule_weight (company_id, parent_id);
CREATE INDEX ON property.rule_weight (company_id, unit_id);
CREATE INDEX ON property.tariff (company_id, tax_group_id);
CREATE INDEX ON property.tariff_step (company_id, parent_id);
CREATE INDEX ON property.meter (company_id, property_id);
CREATE INDEX ON property.meter (company_id, unit_id);
CREATE INDEX ON property.meter (company_id, tariff_id);
CREATE INDEX ON property.reading (company_id, meter_id);
CREATE INDEX ON property.cost (company_id, property_id);
CREATE INDEX ON property.cost (company_id, building_id);
CREATE INDEX ON property.cost (company_id, rule_id);
CREATE INDEX ON property.cost (company_id, bill_id);
CREATE INDEX ON property.inspection (company_id, lease_id);
CREATE INDEX ON property.inspection (company_id, checklist_id);
CREATE INDEX ON property.checklist_point (company_id, parent_id);
CREATE INDEX ON property.inspection_point (company_id, parent_id);
CREATE INDEX ON property.charge (company_id, property_id);
CREATE INDEX ON property.charge (company_id, unit_id);
CREATE INDEX ON property.charge (company_id, lease_id);
CREATE INDEX ON property.charge (company_id, contact_id);
CREATE INDEX ON property.charge (company_id, tax_group_id);
CREATE INDEX ON property.charge (company_id, reading_id);
CREATE INDEX ON property.charge (company_id, cost_id);
CREATE INDEX ON property.charge (company_id, undoes_id);
CREATE INDEX ON property.charge (company_id, invoice_id);
CREATE INDEX ON property.cost_share (company_id, cost_id);
CREATE INDEX ON property.cost_share (company_id, unit_id);
CREATE INDEX ON property.cost_share (company_id, contact_id);
CREATE INDEX ON property.cost_share (company_id, charge_id);
CREATE INDEX ON property.deposit_entry (company_id, lease_id);
CREATE INDEX ON property.deposit_entry (company_id, cash_entry_id);
CREATE INDEX ON property.deposit_entry (company_id, entry_id);
CREATE INDEX ON property.payment (company_id, lease_id);
CREATE INDEX ON property.payment (company_id, receipt_id);
CREATE INDEX ON property.repair (company_id, property_id);
CREATE INDEX ON property.repair (company_id, unit_id);
CREATE INDEX ON property.repair (company_id, contact_id);
CREATE INDEX ON property.repair (company_id, supplier_id);
CREATE INDEX ON property.picture (company_id, repair_id);
CREATE INDEX ON property.picture (company_id, inspection_id);
CREATE INDEX ON property.picture (company_id, reading_id);
CREATE INDEX ON property.picture (company_id, cost_id);
CREATE INDEX ON property.notice (company_id, property_id);
CREATE INDEX ON property.notice (company_id, building_id);
CREATE INDEX ON property.notice_person (company_id, notice_id);
CREATE INDEX ON property.notice_person (company_id, contact_id);
CREATE INDEX ON property.visitor (company_id, unit_id);
CREATE INDEX ON property.property USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON property.unit USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON property.lease USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON property.visitor USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON property.repair USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON property.enquiry USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON property.meter USING gin (name platform.gin_trgm_ops);
