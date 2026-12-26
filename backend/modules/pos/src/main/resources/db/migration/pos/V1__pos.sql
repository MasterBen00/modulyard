CALL platform.open_module_schema('pos');

CREATE TABLE pos.settings (
    company_id          uuid PRIMARY KEY REFERENCES platform.company,
    tax_included        boolean NOT NULL DEFAULT true,
    -- How far below its price a cashier may sell without a manager, in percent.
    max_discount        numeric NOT NULL DEFAULT 10 CHECK (max_discount BETWEEN 0 AND 100),
    returns_by_managers boolean NOT NULL DEFAULT true,
    -- Shop scales print 13 digits: these two, five for the item's code, five for grams, and a check digit.
    weigh_prefix        text CHECK (weigh_prefix ~ '^2[0-9]$'),
    receipt_note        text,
    walk_in_id          uuid,
    FOREIGN KEY (company_id, walk_in_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE pos.till (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    code         text NOT NULL CHECK (code ~ '^[A-Z0-9]{1,6}$'),
    branch_id    uuid,
    warehouse_id uuid,
    account_id   uuid NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE pos.cashier (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    manager    boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
-- Kept apart from the cashier, so it can never be in a list, an export or the history.
CREATE TABLE pos.pin (
    company_id uuid NOT NULL REFERENCES platform.company,
    cashier_id uuid NOT NULL,
    hash       text NOT NULL,
    PRIMARY KEY (company_id, cashier_id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id)
);
CREATE TABLE pos.method (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    kind          text    NOT NULL CHECK (kind IN ('CASH', 'CARD', 'WALLET', 'ACCOUNT', 'CREDIT')),
    account_id    uuid,
    ask_reference boolean NOT NULL DEFAULT false,
    place         integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    CHECK ((account_id IS NOT NULL) = (kind IN ('CARD', 'WALLET'))),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE pos.reason (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    way        text NOT NULL CHECK (way IN ('IN', 'OUT')),
    account_id uuid NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE pos.favourite (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    item_id    uuid    NOT NULL,
    place      integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE pos.shift (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    number       integer     NOT NULL,
    name         text        NOT NULL,
    till_id      uuid        NOT NULL,
    state        text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CLOSED')),
    cashier_id   uuid        NOT NULL,
    opened_at    timestamptz NOT NULL,
    closed_by_id uuid,
    closed_at    timestamptz,
    opening      numeric     NOT NULL CHECK (opening >= 0),
    expected     numeric,
    counted      numeric CHECK (counted >= 0),
    difference   numeric,
    late         integer     NOT NULL DEFAULT 0, -- sales that arrived after closing
    note         text,
    device       text        NOT NULL,
    booked       numeric     NOT NULL DEFAULT 0, -- the part of the difference that is in the books
    UNIQUE (company_id, id),
    UNIQUE (company_id, till_id, number),
    FOREIGN KEY (company_id, till_id) REFERENCES pos.till (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, closed_by_id) REFERENCES pos.cashier (company_id, id)
);
CREATE UNIQUE INDEX one_open_shift ON pos.shift (company_id, till_id) WHERE state = 'OPEN';
CREATE TABLE pos.shift_count (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    method_id  uuid    NOT NULL,
    expected   numeric NOT NULL,
    counted    numeric,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.shift (company_id, id),
    FOREIGN KEY (company_id, method_id) REFERENCES pos.method (company_id, id)
);
CREATE TABLE pos.sale (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    -- Made by the till. Sending a sale again finds this one instead of adding another.
    client_key     text        NOT NULL,
    number         text        NOT NULL,
    shift_id       uuid        NOT NULL,
    till_id        uuid        NOT NULL,
    cashier_id     uuid        NOT NULL,
    contact_id     uuid,
    sold_at        timestamptz NOT NULL,
    date           date        NOT NULL,
    offline        boolean     NOT NULL DEFAULT false,
    return_of_id   uuid,
    approved_by_id uuid,
    tax_included   boolean     NOT NULL,
    net            numeric     NOT NULL,
    tax            numeric     NOT NULL,
    rounding       numeric     NOT NULL,
    total          numeric     NOT NULL,
    goods          text        NOT NULL CHECK (goods IN ('NONE', 'WAITING', 'DONE')),
    goods_problem  text,
    to_check       text,
    note           text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, client_key),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id),
    FOREIGN KEY (company_id, till_id) REFERENCES pos.till (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, approved_by_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, return_of_id) REFERENCES pos.sale (company_id, id)
);
CREATE TABLE pos.sale_line (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    item_id      uuid    NOT NULL,
    description  text    NOT NULL,
    quantity     numeric NOT NULL CHECK (quantity <> 0), -- below zero when it came back
    unit_id      uuid,
    price        numeric NOT NULL CHECK (price >= 0),
    list_price   numeric,
    discount     numeric CHECK (discount BETWEEN 0 AND 100),
    tax_group_id uuid,
    tax_percent  numeric,
    tax          numeric NOT NULL,
    amount       numeric NOT NULL,
    note         text,
    returns_line text, -- the line of an earlier sale
    returns_id   uuid GENERATED ALWAYS AS (returns_line::uuid) STORED,
    damaged      boolean NOT NULL DEFAULT false,
    moved        boolean NOT NULL DEFAULT false,
    cost         numeric,
    UNIQUE (company_id, id),
    CHECK ((quantity < 0) = (returns_line IS NOT NULL)),
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.sale (company_id, id),
    FOREIGN KEY (company_id, returns_id) REFERENCES pos.sale_line (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE INDEX ON pos.sale_line (company_id, returns_id) WHERE returns_id IS NOT NULL;
CREATE INDEX ON pos.sale_line (company_id, item_id);
CREATE TABLE pos.payment (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    method_id  uuid    NOT NULL,
    amount     numeric NOT NULL, -- what stays with us; below zero when it was given back
    received   numeric,
    change     numeric,
    reference  text,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.sale (company_id, id),
    FOREIGN KEY (company_id, method_id) REFERENCES pos.method (company_id, id)
);
CREATE TABLE pos.cash_move (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    client_key text        NOT NULL,
    number     text        NOT NULL,
    shift_id   uuid        NOT NULL,
    cashier_id uuid        NOT NULL,
    reason_id  uuid        NOT NULL,
    way        text        NOT NULL CHECK (way IN ('IN', 'OUT')),
    amount     numeric     NOT NULL CHECK (amount > 0),
    moved_at   timestamptz NOT NULL,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, client_key),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, reason_id) REFERENCES pos.reason (company_id, id)
);
CREATE TABLE pos.approval (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    manager_id uuid        NOT NULL,
    shift_id   uuid        NOT NULL,
    made_at    timestamptz NOT NULL DEFAULT now(),
    used       boolean     NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, manager_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id)
);
-- Which line of a sale a line of a delivery or receipt is for.
CREATE TABLE pos.goods_link (
    company_id       uuid NOT NULL REFERENCES platform.company,
    document_line_id uuid NOT NULL,
    sale_line_id     uuid NOT NULL,
    PRIMARY KEY (company_id, document_line_id),
    FOREIGN KEY (company_id, sale_line_id) REFERENCES pos.sale_line (company_id, id)
);

-- A finished sale never changes. Only what we learn later may be added: whether the goods moved, what they cost, and that someone looked at it.
CREATE FUNCTION pos.guard_sale() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' OR (NEW.client_key, NEW.number, NEW.shift_id, NEW.cashier_id, NEW.sold_at, NEW.date, NEW.net, NEW.tax, NEW.rounding, NEW.total, NEW.return_of_id, NEW.archived_at)
        IS DISTINCT FROM (OLD.client_key, OLD.number, OLD.shift_id, OLD.cashier_id, OLD.sold_at, OLD.date, OLD.net, OLD.tax, OLD.rounding, OLD.total, OLD.return_of_id, OLD.archived_at) THEN
        RAISE EXCEPTION 'A finished sale never changes';
    END IF;
    RETURN NEW;
END $$;
CREATE FUNCTION pos.guard_line() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' OR (NEW.parent_id, NEW.item_id, NEW.quantity, NEW.price, NEW.discount, NEW.tax, NEW.amount, NEW.returns_line) IS DISTINCT FROM (OLD.parent_id, OLD.item_id, OLD.quantity, OLD.price, OLD.discount, OLD.tax, OLD.amount, OLD.returns_line) THEN
        RAISE EXCEPTION 'A finished sale never changes';
    END IF;
    RETURN NEW;
END $$;
CREATE FUNCTION pos.guard_payment() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'A finished sale never changes'; END $$;
CREATE TRIGGER guard BEFORE UPDATE OR DELETE ON pos.sale_line FOR EACH ROW EXECUTE FUNCTION pos.guard_line();
CREATE TRIGGER guard BEFORE UPDATE OR DELETE ON pos.payment FOR EACH ROW EXECUTE FUNCTION pos.guard_payment();

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['till', 'cashier', 'method', 'reason', 'favourite', 'shift', 'sale', 'cash_move'] LOOP
        CALL platform.make_record_table(('pos.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['shift_count', 'sale_line', 'payment'] LOOP
        EXECUTE format('CREATE INDEX ON pos.%I (company_id, parent_id)', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'pos' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('pos.' || name)::regclass);
    END LOOP;
END $$;
CREATE TRIGGER guard BEFORE UPDATE OR DELETE ON pos.sale FOR EACH ROW EXECUTE FUNCTION pos.guard_sale();
CREATE INDEX ON pos.sale (company_id, shift_id);
CREATE INDEX ON pos.sale (company_id, date);
CREATE INDEX ON pos.sale (company_id, contact_id);
CREATE INDEX ON pos.sale (company_id) WHERE goods = 'WAITING' OR to_check IS NOT NULL;
CREATE INDEX ON pos.cash_move (company_id, shift_id);
