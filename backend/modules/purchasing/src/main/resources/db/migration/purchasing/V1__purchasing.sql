CALL platform.open_module_schema('purchasing');

CREATE TABLE purchasing.settings (
    company_id    uuid PRIMARY KEY REFERENCES platform.company,
    over_percent  numeric NOT NULL DEFAULT 0 CHECK (over_percent BETWEEN 0 AND 100),
    under_percent numeric NOT NULL DEFAULT 0 CHECK (under_percent BETWEEN 0 AND 100),
    price_percent numeric NOT NULL DEFAULT 0 CHECK (price_percent BETWEEN 0 AND 100)
);
CREATE TABLE purchasing.supplier_price (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    contact_id   uuid    NOT NULL,
    item_id      uuid    NOT NULL,
    unit_id      uuid,
    price        numeric NOT NULL CHECK (price >= 0),
    min_quantity numeric NOT NULL DEFAULT 0 CHECK (min_quantity >= 0),
    starts_on    date    NOT NULL,
    ends_on      date    CHECK (ends_on >= starts_on),
    days         integer CHECK (days >= 0),
    code         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE INDEX ON purchasing.supplier_price (company_id, item_id, contact_id);

CREATE TABLE purchasing.request (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    number         text NOT NULL DEFAULT 'Draft',
    reason         text NOT NULL CHECK (btrim(reason) <> ''),
    state          text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'APPROVED', 'DONE', 'CANCELLED')),
    date           date NOT NULL,
    needed_on      date,
    department_id  uuid,
    cost_centre_id uuid,
    total          numeric NOT NULL DEFAULT 0,
    note           text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id)
);
CREATE TABLE purchasing.request_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    item_id     uuid,
    description text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    unit_id     uuid,
    price       numeric CHECK (price >= 0),
    supplier_id uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.request (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.quote_request (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    number     text NOT NULL DEFAULT 'Draft',
    state      text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'SENT', 'DONE', 'CANCELLED')),
    date       date NOT NULL,
    answer_by  date,
    request_id uuid,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, request_id) REFERENCES purchasing.request (company_id, id)
);
CREATE TABLE purchasing.quote_request_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    item_id     uuid,
    description text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    unit_id     uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.quote_request (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE purchasing.quote_request_supplier (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    contact_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.quote_request (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.supplier_quote (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    number           text    NOT NULL,
    quote_request_id uuid    NOT NULL,
    contact_id       uuid    NOT NULL,
    state            text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'RECEIVED', 'CHOSEN', 'NOT_CHOSEN')),
    date             date    NOT NULL,
    valid_until      date,
    days             integer CHECK (days >= 0),
    reference        text,
    tax_included     boolean NOT NULL DEFAULT false,
    net              numeric NOT NULL DEFAULT 0,
    tax              numeric NOT NULL DEFAULT 0,
    rounding         numeric NOT NULL DEFAULT 0,
    total            numeric NOT NULL DEFAULT 0,
    note             text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, quote_request_id, contact_id),
    FOREIGN KEY (company_id, quote_request_id) REFERENCES purchasing.quote_request (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.purchase_order (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL DEFAULT 'Draft',
    version_number integer NOT NULL DEFAULT 0,
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'ORDERED', 'DONE', 'CANCELLED')),
    contact_id     uuid    NOT NULL,
    date           date    NOT NULL,
    expected_on    date,
    warehouse_id   uuid,
    branch_id      uuid,
    department_id  uuid,
    cost_centre_id uuid,
    request_id     uuid,
    quote_id       uuid,
    reference      text,
    confirmed_on   date,
    terms          text,
    tax_included   boolean NOT NULL DEFAULT false,
    net            numeric NOT NULL DEFAULT 0,
    tax            numeric NOT NULL DEFAULT 0,
    rounding       numeric NOT NULL DEFAULT 0,
    total          numeric NOT NULL DEFAULT 0,
    approved_total numeric,
    note           text,
    UNIQUE (company_id, id),
    -- An approved order cannot gain value without new approval.
    CONSTRAINT ordered_only_as_approved CHECK (state NOT IN ('ORDERED', 'DONE') OR total <= approved_total),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id),
    FOREIGN KEY (company_id, request_id) REFERENCES purchasing.request (company_id, id),
    FOREIGN KEY (company_id, quote_id) REFERENCES purchasing.supplier_quote (company_id, id)
);
DO $$
DECLARE parent text;
BEGIN
    FOREACH parent IN ARRAY ARRAY['supplier_quote', 'purchase_order'] LOOP
        EXECUTE format('CREATE TABLE purchasing.%I (
            id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position integer NOT NULL,
            item_id uuid, description text NOT NULL, quantity numeric NOT NULL CHECK (quantity > 0), unit_id uuid, price numeric, discount numeric, tax_group_id uuid, tax_percent numeric,
            tax numeric NOT NULL DEFAULT 0, amount numeric NOT NULL DEFAULT 0, expected_on date, received numeric, returned numeric, billed numeric,
            FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.%I (company_id, id), FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
            FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id), FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id))', parent || '_line', parent);
    END LOOP;
END $$;
CREATE TABLE purchasing.service_receipt (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    number        text NOT NULL DEFAULT 'Draft',
    order_id      uuid NOT NULL,
    contact_id    uuid NOT NULL,
    state         text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE', 'CANCELLED')),
    date          date NOT NULL,
    confirm_by_id uuid NOT NULL REFERENCES platform.app_user,
    note          text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES purchasing.purchase_order (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.service_receipt_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    description text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.service_receipt (company_id, id)
);
-- Someone looked at the difference between order, goods and bill, and agreed to pay anyway. It holds only for this exact difference.
CREATE TABLE purchasing.accepted_difference (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    bill_id     uuid        NOT NULL,
    difference  text        NOT NULL,
    note        text        NOT NULL,
    accepted_by uuid        NOT NULL REFERENCES platform.app_user,
    accepted_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id)
);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['supplier_price', 'request', 'quote_request', 'supplier_quote', 'purchase_order', 'service_receipt'] LOOP
        CALL platform.make_record_table(('purchasing.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['request_line', 'quote_request_line', 'quote_request_supplier', 'supplier_quote_line', 'purchase_order_line', 'service_receipt_line'] LOOP
        EXECUTE format('CREATE INDEX ON purchasing.%I (company_id, parent_id)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['request', 'quote_request', 'purchase_order', 'service_receipt'] LOOP
        EXECUTE format('CREATE UNIQUE INDEX ON purchasing.%I (company_id, number) WHERE number <> ''Draft''', name);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'purchasing' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('purchasing.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON purchasing.purchase_order (company_id, contact_id);
CREATE INDEX ON purchasing.purchase_order (company_id, state, expected_on);
