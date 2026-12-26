CALL platform.open_module_schema('sales');

CREATE TABLE sales.settings (
    company_id   uuid PRIMARY KEY REFERENCES platform.company,
    min_margin   numeric NOT NULL DEFAULT 0 CHECK (min_margin BETWEEN 0 AND 100),
    quote_days   integer NOT NULL DEFAULT 30 CHECK (quote_days BETWEEN 1 AND 730),
    -- An order is held when an invoice is this many days late. Empty means never.
    overdue_days integer DEFAULT 0 CHECK (overdue_days >= 0)
);
CREATE TABLE sales.area (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    tag        text,
    UNIQUE (company_id, id)
);
CREATE TABLE sales.team (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    leader_id  uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id)
);
CREATE TABLE sales.team_member (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.team (company_id, id)
);
CREATE TABLE sales.target (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    team_id    uuid,
    person_id  uuid REFERENCES platform.app_user,
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    CHECK (ends_on >= starts_on),
    CHECK (num_nonnulls(team_id, person_id) = 1),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, team_id) REFERENCES sales.team (company_id, id)
);
CREATE TABLE sales.quote (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    number           text    NOT NULL DEFAULT 'Draft',
    version_number   integer NOT NULL DEFAULT 0,
    title            text,
    state            text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'READY', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'CANCELLED')),
    contact_id       uuid    NOT NULL,
    date             date    NOT NULL,
    valid_until      date    NOT NULL,
    team_id          uuid,
    area_id          uuid,
    branch_id        uuid,
    tax_included     boolean NOT NULL DEFAULT false,
    billing          text    NOT NULL DEFAULT 'DELIVERY' CHECK (billing IN ('ORDER', 'DELIVERY', 'MILESTONES')),
    deposit_percent  numeric CHECK (deposit_percent > 0 AND deposit_percent <= 100),
    net              numeric NOT NULL DEFAULT 0,
    tax              numeric NOT NULL DEFAULT 0,
    rounding         numeric NOT NULL DEFAULT 0,
    total            numeric NOT NULL DEFAULT 0,
    approved_total   numeric,
    approved_percent numeric,
    answered_by      text,
    answered_on      date,
    lost_reason      text,
    pictures         boolean NOT NULL DEFAULT false,
    terms            text,
    note             text,
    CHECK (valid_until >= date),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, team_id) REFERENCES sales.team (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES sales.area (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE sales.sales_order (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    number           text    NOT NULL DEFAULT 'Draft',
    version_number   integer NOT NULL DEFAULT 0,
    state            text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'HELD', 'WAITING', 'CONFIRMED', 'DONE', 'CANCELLED')),
    hold_reason      text,
    contact_id       uuid    NOT NULL,
    date             date    NOT NULL,
    promised_on      date,
    warehouse_id     uuid,
    address          text,
    urgent           boolean NOT NULL DEFAULT false,
    reference        text,
    quote_id         uuid,
    team_id          uuid,
    area_id          uuid,
    branch_id        uuid,
    tax_included     boolean NOT NULL DEFAULT false,
    billing          text    NOT NULL DEFAULT 'DELIVERY' CHECK (billing IN ('ORDER', 'DELIVERY', 'MILESTONES')),
    deposit_percent  numeric CHECK (deposit_percent > 0 AND deposit_percent <= 100),
    net              numeric NOT NULL DEFAULT 0,
    tax              numeric NOT NULL DEFAULT 0,
    rounding         numeric NOT NULL DEFAULT 0,
    total            numeric NOT NULL DEFAULT 0,
    approved_total   numeric,
    approved_percent numeric,
    credit_ok        numeric,
    terms            text,
    note             text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, quote_id) REFERENCES sales.quote (company_id, id),
    FOREIGN KEY (company_id, team_id) REFERENCES sales.team (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES sales.area (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
-- An accepted quote becomes one order, however often somebody presses the button.
CREATE UNIQUE INDEX ON sales.sales_order (company_id, quote_id);
DO $$
DECLARE parent text;
BEGIN
    FOREACH parent IN ARRAY ARRAY['quote', 'sales_order'] LOOP
        EXECUTE format('CREATE TABLE sales.%I (
            id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
            section text, item_id uuid, description text NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), unit_id uuid, price numeric NOT NULL, discount numeric, tax_group_id uuid, tax_percent numeric,
            tax numeric NOT NULL DEFAULT 0, amount numeric NOT NULL DEFAULT 0, optional boolean NOT NULL DEFAULT false, chosen boolean NOT NULL DEFAULT false, delivered numeric, returned numeric, billed numeric,
            FOREIGN KEY (company_id, parent_id) REFERENCES sales.%I (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
            FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id))', parent || '_line', parent);
    END LOOP;
END $$;
CREATE TABLE sales.milestone (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    percent    numeric NOT NULL CHECK (percent > 0 AND percent <= 100),
    invoice_id uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
-- Invoices that take or use a deposit of an order. How much is read from their lines.
CREATE TABLE sales.deposit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    order_id   uuid NOT NULL,
    invoice_id uuid NOT NULL,
    UNIQUE (company_id, order_id, invoice_id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE TABLE sales.customer_return (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    number      text NOT NULL DEFAULT 'Draft',
    state       text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE', 'CANCELLED')),
    order_id    uuid NOT NULL,
    contact_id  uuid NOT NULL,
    date        date NOT NULL,
    outcome     text NOT NULL DEFAULT 'CREDIT' CHECK (outcome IN ('CREDIT', 'REFUND', 'EXCHANGE')),
    account_id  uuid,
    credited    numeric,
    refunded    numeric,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE sales.customer_return_line (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    parent_id     uuid    NOT NULL,
    position      integer NOT NULL,
    order_line_id text    NOT NULL,
    description   text    NOT NULL,
    quantity      numeric NOT NULL CHECK (quantity >= 0),
    reason        text    NOT NULL DEFAULT 'OTHER' CHECK (reason IN ('BROKEN', 'WRONG', 'LATE', 'NOT_NEEDED', 'OTHER')),
    condition     text    NOT NULL DEFAULT 'GOOD' CHECK (condition IN ('GOOD', 'DAMAGED')),
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.customer_return (company_id, id)
);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['area', 'team', 'target', 'quote', 'sales_order', 'customer_return'] LOOP
        CALL platform.make_record_table(('sales.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['team_member', 'quote_line', 'sales_order_line', 'milestone', 'customer_return_line'] LOOP
        EXECUTE format('CREATE INDEX ON sales.%I (company_id, parent_id)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['quote', 'sales_order', 'customer_return'] LOOP
        EXECUTE format('CREATE UNIQUE INDEX ON sales.%I (company_id, number) WHERE number <> ''Draft''', name);
        EXECUTE format('CREATE INDEX ON sales.%I (company_id, contact_id)', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'sales' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('sales.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON sales.sales_order (company_id, state, date);
