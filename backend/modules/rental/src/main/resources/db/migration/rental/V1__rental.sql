CALL platform.open_module_schema('rental');
-- Lets one constraint compare both what is taken and when.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;

CREATE TABLE rental.settings (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL UNIQUE REFERENCES platform.company,
    terms      text,
    early      text NOT NULL DEFAULT 'RECALCULATE' CHECK (early IN ('RECALCULATE', 'KEEP')),
    quote_days integer NOT NULL DEFAULT 7 CHECK (quote_days BETWEEN 1 AND 365),
    opens      text NOT NULL DEFAULT '09:00' CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$')
);
CREATE TABLE rental.season (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    every_year boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on)
);
CREATE TABLE rental.rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    note       text,
    UNIQUE (company_id, id)
);
CREATE TABLE rental.rate_price (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    per        text    NOT NULL CHECK (per IN ('HOUR', 'DAY', 'WEEK', 'MONTH')),
    price      numeric NOT NULL CHECK (price >= 0),
    season_id  uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.rate (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, season_id) REFERENCES rental.season (company_id, id)
);
CREATE TABLE rental.document_kind (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    UNIQUE (company_id, id)
);
CREATE TABLE rental.item (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL CHECK (btrim(name) <> ''),
    kind            text    NOT NULL CHECK (kind IN ('UNIT', 'COUNTED', 'KIT')),
    item_id         uuid,
    rate_id         uuid,
    stock           integer NOT NULL DEFAULT 0 CHECK (stock BETWEEN 0 AND 1000000),
    held            integer NOT NULL DEFAULT 0 CHECK (held >= 0),
    prepare_minutes integer NOT NULL DEFAULT 0 CHECK (prepare_minutes BETWEEN 0 AND 43200),
    deposit         numeric NOT NULL DEFAULT 0 CHECK (deposit >= 0),
    worth           numeric CHECK (worth >= 0),
    grace_minutes   integer NOT NULL DEFAULT 0 CHECK (grace_minutes BETWEEN 0 AND 10080),
    late_per        text    CHECK (late_per IN ('HOUR', 'DAY')),
    late_price      numeric CHECK (late_price >= 0),
    late_most_day   numeric CHECK (late_most_day >= 0),
    late_most       numeric CHECK (late_most >= 0),
    photos          boolean NOT NULL DEFAULT false,
    about           text,
    UNIQUE (company_id, id),
    CHECK (held <= stock),
    CHECK ((late_per IS NULL) = (late_price IS NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, rate_id) REFERENCES rental.rate (company_id, id)
);
CREATE TABLE rental.item_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    part_id    uuid    NOT NULL,
    quantity   integer NOT NULL CHECK (quantity BETWEEN 1 AND 1000),
    included   boolean NOT NULL DEFAULT false,
    CHECK (part_id <> parent_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.item (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, part_id) REFERENCES rental.item (company_id, id)
);
CREATE TABLE rental.item_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    moment     text    NOT NULL DEFAULT 'BOTH' CHECK (moment IN ('OUT', 'BACK', 'BOTH')),
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.item (company_id, id) ON DELETE CASCADE
);
CREATE TABLE rental.item_document (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind_id    uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.item (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, kind_id) REFERENCES rental.document_kind (company_id, id)
);
CREATE TABLE rental.unit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid NOT NULL,
    serial     text,
    state      text NOT NULL DEFAULT 'READY' CHECK (state IN ('READY', 'REPAIR', 'HOLD', 'RETIRED')),
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id)
);
CREATE TABLE rental.block (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   integer NOT NULL DEFAULT 1 CHECK (quantity >= 1),
    starts_on  date    NOT NULL,
    ends_on    date,
    state      text    NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'ENDED')),
    note       text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
CREATE TABLE rental.customer_document (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    contact_id  uuid NOT NULL,
    kind_id     uuid NOT NULL,
    valid_until date,
    state       text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'ACCEPTED', 'REFUSED')),
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, kind_id) REFERENCES rental.document_kind (company_id, id)
);

-- One paper from the first quote to the last bill.
CREATE TABLE rental.contract (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    number      text        NOT NULL,
    contact_id  uuid        NOT NULL,
    state       text        NOT NULL DEFAULT 'QUOTE' CHECK (state IN ('QUOTE', 'WAITING', 'RESERVED', 'OUT', 'BACK', 'CLOSED', 'CANCELLED')),
    -- What was agreed: clock times in a time zone. The moments follow from them.
    start_date  date        NOT NULL,
    start_time  text        NOT NULL CHECK (start_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    end_date    date        NOT NULL,
    end_time    text        NOT NULL CHECK (end_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    time_zone   text        NOT NULL,
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL,
    valid_until date,
    rent        numeric     NOT NULL DEFAULT 0 CHECK (rent >= 0),
    deposit     numeric     NOT NULL DEFAULT 0 CHECK (deposit >= 0),
    branch_id   uuid,
    signed_at   timestamptz,
    note        text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_at > starts_at),
    CHECK (state NOT IN ('OUT', 'BACK', 'CLOSED') OR signed_at IS NOT NULL),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE rental.contract_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   integer NOT NULL CHECK (quantity BETWEEN 1 AND 100000),
    comes_with text,
    amount     numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.contract (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
-- The agreement behind each line: its prices and rules as they were, and what really happened. Lines are written anew when a quote is saved, so this only checks them at the end.
CREATE TABLE rental.hire (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    contract_id uuid        NOT NULL,
    line_id     uuid        NOT NULL,
    part_of     uuid,
    item_id     uuid        NOT NULL,
    unit_id     uuid,
    quantity    integer     NOT NULL CHECK (quantity >= 1),
    kit         boolean     NOT NULL,
    terms       jsonb       NOT NULL,
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL,
    out_at      timestamptz,
    back_at     timestamptz,
    UNIQUE (company_id, line_id),
    CHECK (ends_at > starts_at),
    CHECK (back_at IS NULL OR out_at IS NOT NULL),
    CHECK (unit_id IS NULL OR quantity = 1),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, line_id) REFERENCES rental.contract_line (company_id, id) DEFERRABLE INITIALLY DEFERRED,
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
-- A unit is with one customer at a time, whatever was planned.
CREATE UNIQUE INDEX one_customer_at_a_time ON rental.hire (company_id, unit_id) WHERE out_at IS NOT NULL AND back_at IS NULL;

-- What is in use when, with preparation time after it. The database refuses any overlap of a unit, and more pieces than there are.
CREATE TABLE rental.taken (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    item_id     uuid        NOT NULL,
    unit_id     uuid,
    quantity    integer     NOT NULL CHECK (quantity >= 1),
    during      tstzrange   NOT NULL CHECK (NOT isempty(during)),
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz,
    contract_id uuid,
    line_id     uuid,
    block_id    uuid,
    CHECK (num_nonnulls(contract_id, block_id) = 1),
    CHECK ((contract_id IS NULL) = (line_id IS NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, line_id) REFERENCES rental.contract_line (company_id, id) DEFERRABLE INITIALLY DEFERRED,
    FOREIGN KEY (company_id, block_id) REFERENCES rental.block (company_id, id),
    CONSTRAINT never_twice EXCLUDE USING gist (company_id WITH =, unit_id WITH =, during WITH &&) WHERE (unit_id IS NOT NULL)
);

-- The contract as the customer saw and signed it.
CREATE TABLE rental.signed (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    contract_id uuid        NOT NULL,
    page        text        NOT NULL,
    hash        text        NOT NULL,
    signer      text        NOT NULL CHECK (btrim(signer) <> ''),
    signed_at   timestamptz NOT NULL DEFAULT now(),
    made_by     uuid REFERENCES platform.app_user,
    void_at     timestamptz,
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id)
);
CREATE UNIQUE INDEX one_signed_contract ON rental.signed (company_id, contract_id) WHERE void_at IS NULL;

CREATE TABLE rental.handover (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    name        text        NOT NULL,
    contract_id uuid        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('OUT', 'BACK', 'SWAP')),
    at          timestamptz NOT NULL,
    person      text,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id)
);
CREATE TABLE rental.handover_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    quantity   integer NOT NULL CHECK (quantity >= 1),
    damaged    integer NOT NULL DEFAULT 0 CHECK (damaged >= 0),
    missing    integer NOT NULL DEFAULT 0 CHECK (missing >= 0),
    note       text,
    CHECK (damaged + missing <= quantity),
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.handover (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
CREATE TABLE rental.handover_check (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    about      text    NOT NULL,
    text       text    NOT NULL,
    good       boolean NOT NULL,
    note       text,
    CHECK (good OR coalesce(btrim(note), '') <> ''),
    FOREIGN KEY (company_id, parent_id) REFERENCES rental.handover (company_id, id) ON DELETE CASCADE
);
CREATE TABLE rental.damage (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    contract_id  uuid    NOT NULL,
    kind         text    NOT NULL CHECK (kind IN ('DAMAGE', 'MISSING', 'REPAIR')),
    item_id      uuid    NOT NULL,
    unit_id      uuid,
    quantity     integer NOT NULL DEFAULT 1 CHECK (quantity >= 1),
    reason       text    NOT NULL CHECK (btrim(reason) <> ''),
    proof        text,
    amount       numeric CHECK (amount >= 0),
    tax_group_id uuid,
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CHARGED', 'DROPPED')),
    note         text,
    UNIQUE (company_id, id),
    CHECK (state <> 'CHARGED' OR coalesce(amount, 0) > 0),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
-- The id is also the name of the file. A picture is proof, so it is never changed or removed.
CREATE TABLE rental.picture (
    id           uuid PRIMARY KEY,
    company_id   uuid        NOT NULL REFERENCES platform.company,
    contract_id  uuid        NOT NULL,
    handover_id  uuid,
    damage_id    uuid,
    kind         text        NOT NULL CHECK (kind IN ('PHOTO', 'SIGNATURE')),
    about        text,
    content_type text        NOT NULL,
    size         integer     NOT NULL,
    made_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(handover_id, damage_id) >= 1),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, handover_id) REFERENCES rental.handover (company_id, id),
    FOREIGN KEY (company_id, damage_id) REFERENCES rental.damage (company_id, id)
);
-- A phone with a bad connection may send the same thing twice.
CREATE TABLE rental.phone_action (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    key         uuid        NOT NULL,
    contract_id uuid        NOT NULL,
    made_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, key),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id)
);

CREATE TABLE rental.bill (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    contract_id uuid        NOT NULL,
    invoice_id  uuid,
    total       numeric     NOT NULL,
    made_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    CHECK (invoice_id IS NOT NULL OR total = 0),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
-- Everything that makes up the final bill, one row for each reason. Rows are never changed: a correction is another row.
-- A quote that is opened again gets new lines, so line_id may point to one that is gone.
CREATE TABLE rental.charge (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    contract_id  uuid        NOT NULL,
    line_id      uuid,
    item_id      uuid,
    unit_id      uuid,
    kind         text        NOT NULL CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER')),
    text         text        NOT NULL,
    from_at      timestamptz,
    to_at        timestamptz,
    quantity     integer     NOT NULL DEFAULT 1,
    amount       numeric     NOT NULL,
    steps        jsonb       NOT NULL DEFAULT '[]',
    reason       text,
    tax_group_id uuid,
    damage_id    uuid,
    undoes_id    uuid,
    bill_id      uuid,
    made_at      timestamptz NOT NULL DEFAULT now(),
    made_by      uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, undoes_id),
    CHECK (undoes_id IS NULL AND kind NOT IN ('OTHER', 'SWAP') OR coalesce(btrim(reason), '') <> ''),
    CHECK ((damage_id IS NOT NULL) = (kind IN ('DAMAGE', 'MISSING', 'REPAIR'))),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, damage_id) REFERENCES rental.damage (company_id, id),
    FOREIGN KEY (company_id, undoes_id) REFERENCES rental.charge (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES rental.bill (company_id, id)
);
CREATE TABLE rental.deposit_entry (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    contract_id   uuid        NOT NULL,
    kind          text        NOT NULL CHECK (kind IN ('RECEIVED', 'RETURNED', 'KEPT')),
    amount        numeric     NOT NULL CHECK (amount > 0),
    date          date        NOT NULL,
    reason        text,
    cash_entry_id uuid,
    entry_id      uuid,
    made_at       timestamptz NOT NULL DEFAULT now(),
    made_by       uuid REFERENCES platform.app_user,
    CHECK (kind <> 'KEPT' OR coalesce(btrim(reason), '') <> ''),
    CHECK ((kind = 'KEPT') = (entry_id IS NOT NULL)),
    CHECK ((kind = 'KEPT') = (cash_entry_id IS NULL)),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, cash_entry_id) REFERENCES accounting.cash_entry (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
-- Receipts in the books that belong to a contract.
CREATE TABLE rental.payment (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    contract_id uuid NOT NULL,
    receipt_id  uuid NOT NULL,
    UNIQUE (company_id, receipt_id),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id)
);

-- ---- rules that hold whatever the app does

-- The most pieces in use at one moment of a time span, without one row.
CREATE FUNCTION rental.most_taken(item uuid, span tstzrange, without uuid) RETURNS bigint LANGUAGE sql VOLATILE AS $$
    WITH near AS (SELECT t.during, t.quantity FROM rental.taken t WHERE t.item_id = item AND t.during && span AND t.id IS DISTINCT FROM without),
         moments AS (SELECT lower(span) AS at UNION SELECT lower(during) FROM near WHERE span @> lower(during))
    SELECT coalesce(max((SELECT coalesce(sum(n.quantity), 0) FROM near n WHERE n.during @> m.at)), 0) FROM moments m;
$$;

CREATE FUNCTION rental.check_taken() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE have integer; ready text;
BEGIN
    IF NEW.unit_id IS NOT NULL THEN
        IF NEW.contract_id IS NOT NULL AND (TG_OP = 'INSERT' OR NEW.unit_id IS DISTINCT FROM OLD.unit_id) THEN
            SELECT state INTO ready FROM rental.unit WHERE id = NEW.unit_id FOR SHARE;
            IF ready <> 'READY' THEN RAISE EXCEPTION 'unit_not_ready' USING ERRCODE = 'RN001'; END IF;
        END IF;
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.quantity <= OLD.quantity AND NEW.during <@ OLD.during AND NEW.item_id = OLD.item_id THEN RETURN NEW; END IF;
    -- Everyone who wants pieces of this item waits here, so each counts what the one before took.
    SELECT stock - held INTO have FROM rental.item WHERE id = NEW.item_id FOR NO KEY UPDATE;
    IF rental.most_taken(NEW.item_id, NEW.during, NEW.id) + NEW.quantity > have THEN RAISE EXCEPTION 'too_many' USING ERRCODE = 'RN002'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_taken BEFORE INSERT OR UPDATE ON rental.taken FOR EACH ROW EXECUTE FUNCTION rental.check_taken();

-- Fewer pieces than were promised would be a double promise too. Pieces that break are held instead, which is always possible.
CREATE FUNCTION rental.check_stock() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.stock < rental.most_taken(NEW.id, tstzrange(now(), NULL), NULL) THEN RAISE EXCEPTION 'too_many' USING ERRCODE = 'RN002'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_stock BEFORE UPDATE OF stock ON rental.item FOR EACH ROW WHEN (NEW.stock < OLD.stock) EXECUTE FUNCTION rental.check_stock();

CREATE FUNCTION rental.check_hire() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE signed timestamptz; ready text; have integer; out_now bigint;
BEGIN
    SELECT signed_at INTO signed FROM rental.contract WHERE id = OLD.contract_id;
    IF TG_OP = 'DELETE' THEN
        IF signed IS NOT NULL THEN RAISE EXCEPTION 'A signed contract keeps its lines.'; END IF;
        RETURN OLD;
    END IF;
    IF signed IS NOT NULL AND (NEW.terms <> OLD.terms OR NEW.starts_at <> OLD.starts_at OR NEW.quantity <> OLD.quantity OR NEW.line_id <> OLD.line_id OR NEW.contract_id <> OLD.contract_id) THEN
        RAISE EXCEPTION 'A signed contract keeps its prices and rules.';
    END IF;
    IF NEW.out_at IS NOT NULL AND (OLD.out_at IS NULL OR NEW.unit_id IS DISTINCT FROM OLD.unit_id) THEN
        IF signed IS NULL THEN RAISE EXCEPTION 'Only a signed contract can be handed over.'; END IF;
        IF NEW.kit THEN RETURN NEW; END IF;
        IF NEW.unit_id IS NOT NULL THEN
            SELECT state INTO ready FROM rental.unit WHERE id = NEW.unit_id FOR SHARE;
            IF ready <> 'READY' THEN RAISE EXCEPTION 'unit_not_ready' USING ERRCODE = 'RN001'; END IF;
        ELSE
            SELECT stock - held INTO have FROM rental.item WHERE id = NEW.item_id AND kind = 'COUNTED' FOR NO KEY UPDATE;
            SELECT coalesce(sum(quantity), 0) INTO out_now FROM rental.hire WHERE item_id = NEW.item_id AND out_at IS NOT NULL AND back_at IS NULL AND id <> NEW.id;
            IF have IS NULL OR out_now + NEW.quantity > have THEN RAISE EXCEPTION 'too_many' USING ERRCODE = 'RN002'; END IF;
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_hire BEFORE UPDATE OR DELETE ON rental.hire FOR EACH ROW EXECUTE FUNCTION rental.check_hire();

-- The moments always follow from the agreed day, clock time and time zone. A signed contract keeps its time zone.
CREATE FUNCTION rental.set_moments() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.signed_at IS NULL OR NEW.time_zone IS NULL THEN SELECT c.time_zone INTO NEW.time_zone FROM platform.company c WHERE c.id = NEW.company_id; END IF;
    NEW.starts_at := (NEW.start_date + NEW.start_time::time) AT TIME ZONE NEW.time_zone;
    NEW.ends_at := (NEW.end_date + NEW.end_time::time) AT TIME ZONE NEW.time_zone;
    RETURN NEW;
END $$;
CREATE TRIGGER set_moments BEFORE INSERT OR UPDATE ON rental.contract FOR EACH ROW EXECUTE FUNCTION rental.set_moments();

-- Returned and kept can never be more than received, and a contract closes only when they are equal.
CREATE FUNCTION rental.deposit_held(contract uuid) RETURNS numeric LANGUAGE sql VOLATILE AS $$
    SELECT coalesce(sum(CASE kind WHEN 'RECEIVED' THEN amount ELSE -amount END), 0) FROM rental.deposit_entry WHERE contract_id = contract;
$$;
CREATE FUNCTION rental.check_deposit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE at text;
BEGIN
    SELECT state INTO at FROM rental.contract WHERE id = NEW.contract_id FOR NO KEY UPDATE;
    IF at = 'CLOSED' THEN RAISE EXCEPTION 'This contract is closed.'; END IF;
    IF NEW.kind <> 'RECEIVED' AND rental.deposit_held(NEW.contract_id) < NEW.amount THEN RAISE EXCEPTION 'more_than_held' USING ERRCODE = 'RN003'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_deposit BEFORE INSERT ON rental.deposit_entry FOR EACH ROW EXECUTE FUNCTION rental.check_deposit();
CREATE FUNCTION rental.check_close() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF rental.deposit_held(NEW.id) <> 0 THEN RAISE EXCEPTION 'The deposit is not settled.'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_close BEFORE UPDATE OF state ON rental.contract FOR EACH ROW WHEN (NEW.state = 'CLOSED' AND OLD.state <> 'CLOSED') EXECUTE FUNCTION rental.check_close();

CREATE FUNCTION rental.check_charge() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.bill_id IS NOT NULL OR to_jsonb(NEW) - 'bill_id' <> to_jsonb(OLD) - 'bill_id' THEN RAISE EXCEPTION 'A line of the bill is never changed.'; END IF;
        RETURN NEW;
    END IF;
    IF NEW.damage_id IS NOT NULL AND NEW.undoes_id IS NULL AND NOT EXISTS (
        SELECT 1 FROM rental.damage d WHERE d.id = NEW.damage_id AND d.contract_id = NEW.contract_id AND (btrim(d.proof) <> '' OR EXISTS (SELECT 1 FROM rental.picture p WHERE p.damage_id = d.id AND p.kind = 'PHOTO'))) THEN
        RAISE EXCEPTION 'A damage charge needs a photo or other proof.';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_charge BEFORE INSERT OR UPDATE ON rental.charge FOR EACH ROW EXECUTE FUNCTION rental.check_charge();

CREATE FUNCTION rental.check_signed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.void_at IS NOT NULL OR to_jsonb(NEW) - 'void_at' <> to_jsonb(OLD) - 'void_at' THEN RAISE EXCEPTION 'A signed contract is never changed.'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_signed BEFORE UPDATE ON rental.signed FOR EACH ROW EXECUTE FUNCTION rental.check_signed();

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['season', 'rate', 'document_kind', 'item', 'unit', 'block', 'customer_document', 'contract', 'handover', 'damage'] LOOP
        CALL platform.make_record_table(('rental.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'rental' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('rental.' || name)::regclass);
    END LOOP;
END $$;
REVOKE UPDATE, DELETE ON rental.deposit_entry, rental.picture, rental.phone_action FROM modulyard_app;
REVOKE DELETE ON rental.charge, rental.signed, rental.bill, rental.payment, rental.handover, rental.damage FROM modulyard_app;

CREATE INDEX ON rental.rate_price (company_id, parent_id);
CREATE INDEX ON rental.item_part (company_id, parent_id);
CREATE INDEX ON rental.item_check (company_id, parent_id);
CREATE INDEX ON rental.item_document (company_id, parent_id);
CREATE INDEX ON rental.unit (company_id, item_id);
CREATE INDEX ON rental.block (company_id, item_id);
CREATE INDEX ON rental.customer_document (company_id, contact_id);
CREATE INDEX ON rental.contract (company_id, start_date);
CREATE INDEX ON rental.contract (company_id, contact_id);
CREATE INDEX ON rental.contract_line (company_id, parent_id);
CREATE INDEX ON rental.hire (company_id, contract_id);
CREATE INDEX ON rental.hire (company_id, item_id) WHERE out_at IS NOT NULL AND back_at IS NULL;
CREATE INDEX ON rental.taken USING gist (company_id, item_id, during);
CREATE INDEX ON rental.taken (company_id, contract_id);
CREATE INDEX ON rental.taken (company_id, block_id);
CREATE INDEX ON rental.handover (company_id, contract_id);
CREATE INDEX ON rental.handover_line (company_id, parent_id);
CREATE INDEX ON rental.handover_check (company_id, parent_id);
CREATE INDEX ON rental.damage (company_id, contract_id);
CREATE INDEX ON rental.picture (company_id, contract_id);
CREATE INDEX ON rental.picture (company_id, damage_id);
CREATE INDEX ON rental.charge (company_id, contract_id);
CREATE INDEX ON rental.bill (company_id, contract_id);
CREATE INDEX ON rental.bill (company_id, invoice_id);
CREATE INDEX ON rental.deposit_entry (company_id, contract_id);
CREATE INDEX ON rental.deposit_entry (company_id, cash_entry_id);
CREATE INDEX ON rental.payment (company_id, contract_id);
CREATE INDEX ON rental.contract USING gin (number platform.gin_trgm_ops);
CREATE INDEX ON rental.item USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON rental.unit USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON rental.unit USING gin (serial platform.gin_trgm_ops);
