CALL platform.open_module_schema('accounting');

CREATE TABLE accounting.settings (
    company_id    uuid PRIMARY KEY REFERENCES platform.company,
    locked_until  date,
    round_to      numeric CHECK (round_to > 0),
    payment_days  integer   NOT NULL DEFAULT 30 CHECK (payment_days BETWEEN 0 AND 3650),
    reminder_days integer[] NOT NULL DEFAULT '{}'
);

-- role names the accounts the app itself posts to, such as SALES.
CREATE TABLE accounting.account (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    code       text NOT NULL,
    kind       text NOT NULL CHECK (kind IN ('BANK', 'RECEIVABLE', 'CURRENT_ASSET', 'FIXED_ASSET', 'PAYABLE', 'CURRENT_LIABILITY',
                                             'LONG_LIABILITY', 'EQUITY', 'INCOME', 'COST_OF_SALES', 'EXPENSE', 'OTHER_INCOME')),
    role       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    UNIQUE (company_id, role)
);
CREATE TABLE accounting.cost_centre (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
CREATE TABLE accounting.item_accounts (
    id                  uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id          uuid NOT NULL REFERENCES platform.company,
    name                text NOT NULL,
    item_id             uuid,
    category_id         uuid,
    sales_account_id    uuid,
    purchase_account_id uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    UNIQUE (company_id, category_id),
    CHECK ((item_id IS NULL) <> (category_id IS NULL)),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id),
    FOREIGN KEY (company_id, sales_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, purchase_account_id) REFERENCES accounting.account (company_id, id)
);
-- Tax kept back from a payment and paid to the government for the supplier.
CREATE TABLE accounting.withholding (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    with_tax   boolean NOT NULL DEFAULT false,
    source     text,
    UNIQUE (company_id, id)
);
CREATE TABLE accounting.withholding_rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    starts_on  date    NOT NULL,
    percent    numeric NOT NULL CHECK (percent BETWEEN 0 AND 100),
    UNIQUE (company_id, parent_id, starts_on),
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.withholding (company_id, id)
);

-- ---- the ledger
CREATE TABLE accounting.entry (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    number        text NOT NULL DEFAULT 'Draft',
    date          date NOT NULL,
    journal       text NOT NULL CHECK (journal IN ('GENERAL', 'SALES', 'PURCHASES', 'CASH', 'STOCK', 'PAYROLL', 'OPENING')),
    state         text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED')),
    description   text,
    reverses_id   uuid,
    source_type   text,
    source_id     uuid,
    source_number text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, reverses_id),
    FOREIGN KEY (company_id, reverses_id) REFERENCES accounting.entry (company_id, id)
);
CREATE UNIQUE INDEX entry_number ON accounting.entry (company_id, number) WHERE number <> 'Draft';
CREATE TABLE accounting.entry_line (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    parent_id      uuid    NOT NULL,
    position       integer NOT NULL,
    account_id     uuid    NOT NULL,
    contact_id     uuid,
    cost_centre_id uuid,
    description    text,
    debit          numeric CHECK (debit >= 0),
    credit         numeric CHECK (credit >= 0),
    CHECK (coalesce(debit, 0) = 0 OR coalesce(credit, 0) = 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id)
);
CREATE INDEX ON accounting.entry (company_id, date) WHERE state = 'POSTED';
CREATE INDEX ON accounting.entry (company_id, source_id);
CREATE INDEX ON accounting.entry_line (company_id, account_id);
CREATE INDEX ON accounting.entry_line (company_id, contact_id);
-- What each posting says about tax, kept apart because a 0% sale has no ledger line.
CREATE TABLE accounting.tax_entry (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    entry_id     uuid    NOT NULL,
    side         text    NOT NULL CHECK (side IN ('SALES', 'PURCHASES')),
    tax_group_id uuid    NOT NULL,
    percent      numeric NOT NULL,
    base         numeric NOT NULL,
    tax          numeric NOT NULL,
    claimable    boolean NOT NULL,
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE INDEX ON accounting.tax_entry (company_id, entry_id);

-- These rules hold even if our own code is wrong: a posted entry balances, stays as it is, and never lands in a closed period.
CREATE FUNCTION accounting.guard_entry() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    difference numeric;
    amount     integer;
    closed     date;
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.state = 'POSTED' THEN RAISE EXCEPTION 'A posted entry never changes'; END IF;
    IF TG_OP = 'INSERT' AND NEW.state = 'POSTED' THEN RAISE EXCEPTION 'Add the lines before posting'; END IF;
    IF TG_OP = 'UPDATE' AND NEW.state = 'POSTED' THEN
        SELECT coalesce(sum(coalesce(debit, 0) - coalesce(credit, 0)), 0), count(*) INTO difference, amount
          FROM accounting.entry_line WHERE company_id = NEW.company_id AND parent_id = NEW.id;
        IF difference <> 0 OR amount < 2 THEN RAISE EXCEPTION 'Entry does not balance'; END IF;
        SELECT locked_until INTO closed FROM accounting.settings WHERE company_id = NEW.company_id FOR SHARE;
        IF NEW.date <= closed THEN RAISE EXCEPTION 'This period is closed'; END IF;
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON accounting.entry FOR EACH ROW EXECUTE FUNCTION accounting.guard_entry();
CREATE FUNCTION accounting.guard_line() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM accounting.entry WHERE state = 'POSTED' AND id IN (
            CASE WHEN TG_OP <> 'INSERT' THEN OLD.parent_id END, CASE WHEN TG_OP <> 'DELETE' THEN NEW.parent_id END)) THEN
        RAISE EXCEPTION 'A posted entry never changes';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER guard BEFORE INSERT OR UPDATE OR DELETE ON accounting.entry_line FOR EACH ROW EXECUTE FUNCTION accounting.guard_line();

-- ---- what customers and suppliers still owe or are owed
CREATE TABLE accounting.open_item (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    side        text    NOT NULL CHECK (side IN ('CUSTOMER', 'SUPPLIER')),
    owed        boolean NOT NULL, -- true raises what is owed, such as an invoice; false lowers it, such as a payment
    contact_id  uuid    NOT NULL,
    entry_id    uuid    NOT NULL,
    source_type text,
    source_id   uuid,
    number      text    NOT NULL,
    date        date    NOT NULL,
    due_on      date    NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    balance     numeric NOT NULL CHECK (balance BETWEEN 0 AND amount),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE INDEX ON accounting.open_item (company_id, contact_id);
CREATE INDEX ON accounting.open_item (company_id, source_id);
CREATE INDEX ON accounting.open_item (company_id, side, due_on) WHERE balance > 0;
CREATE TABLE accounting.settlement (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    owed_id    uuid        NOT NULL,
    paid_id    uuid        NOT NULL,
    amount     numeric     NOT NULL CHECK (amount > 0),
    date       date        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    undone_at  timestamptz,
    FOREIGN KEY (company_id, owed_id) REFERENCES accounting.open_item (company_id, id),
    FOREIGN KEY (company_id, paid_id) REFERENCES accounting.open_item (company_id, id)
);
CREATE INDEX ON accounting.settlement (company_id, owed_id);
CREATE INDEX ON accounting.settlement (company_id, paid_id);
CREATE TABLE accounting.reminder (
    company_id   uuid        NOT NULL REFERENCES platform.company,
    open_item_id uuid        NOT NULL,
    days         integer     NOT NULL,
    sent_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, open_item_id, days),
    FOREIGN KEY (company_id, open_item_id) REFERENCES accounting.open_item (company_id, id)
);

-- ---- documents. Sales and purchases have the same shape.
DO $$
DECLARE
    doc text; pay text; other text;
BEGIN
    FOREACH doc IN ARRAY ARRAY['invoice', 'bill'] LOOP
        pay := CASE doc WHEN 'invoice' THEN 'receipt' ELSE 'supplier_payment' END;
        EXECUTE format($t$
            CREATE TABLE accounting.%1$I (
                id uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id uuid NOT NULL REFERENCES platform.company,
                number text NOT NULL DEFAULT 'Draft',
                kind text NOT NULL CHECK (kind IN ('NORMAL', 'CREDIT', 'DEBIT')),
                state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'PAID')),
                contact_id uuid NOT NULL,
                address text,
                date date NOT NULL,
                due_on date,
                reference text,
                same_reference_ok boolean NOT NULL DEFAULT false,
                branch_id uuid,
                tax_included boolean NOT NULL DEFAULT false,
                against_id uuid,
                note text,
                net numeric NOT NULL DEFAULT 0,
                tax numeric NOT NULL DEFAULT 0,
                rounding numeric NOT NULL DEFAULT 0,
                total numeric NOT NULL DEFAULT 0 CHECK (total >= 0),
                balance numeric NOT NULL DEFAULT 0 CHECK (balance BETWEEN 0 AND total),
                entry_id uuid,
                UNIQUE (company_id, id),
                CHECK (state = 'DRAFT' OR (number <> 'Draft' AND total = net + tax + rounding)),
                FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
                FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
                FOREIGN KEY (company_id, against_id) REFERENCES accounting.%1$I (company_id, id),
                FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
            );
            CREATE UNIQUE INDEX %1$s_number ON accounting.%1$I (company_id, number) WHERE number <> 'Draft';
            CREATE INDEX ON accounting.%1$I (company_id, contact_id);
            CREATE INDEX ON accounting.%1$I (company_id, date);
            CREATE TABLE accounting.%1$s_line (
                id uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id uuid NOT NULL REFERENCES platform.company,
                parent_id uuid NOT NULL,
                position integer NOT NULL,
                item_id uuid,
                description text NOT NULL,
                quantity numeric NOT NULL CHECK (quantity > 0),
                unit_id uuid,
                price numeric NOT NULL CHECK (price >= 0),
                discount numeric CHECK (discount BETWEEN 0 AND 100),
                tax_group_id uuid,
                tax_percent numeric,
                account_id uuid,
                cost_centre_id uuid,
                amount numeric NOT NULL,
                tax numeric NOT NULL DEFAULT 0,
                FOREIGN KEY (company_id, parent_id) REFERENCES accounting.%1$I (company_id, id),
                FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
                FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id),
                FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
                FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
                FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id)
            );
            CREATE INDEX ON accounting.%1$s_line (company_id, parent_id);
            CREATE TABLE accounting.%2$I (
                id uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id uuid NOT NULL REFERENCES platform.company,
                number text NOT NULL DEFAULT 'Draft',
                kind text NOT NULL CHECK (kind IN ('PAYMENT', 'REFUND')),
                state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED', 'REVERSED')),
                contact_id uuid NOT NULL,
                date date NOT NULL,
                account_id uuid NOT NULL,
                method text CHECK (method IN ('CASH', 'BANK', 'CHEQUE', 'CARD', 'WALLET', 'OTHER')),
                reference text,
                amount numeric NOT NULL CHECK (amount >= 0),
                withholding_id uuid,
                withheld numeric NOT NULL DEFAULT 0 CHECK (withheld >= 0),
                unused numeric NOT NULL DEFAULT 0 CHECK (unused BETWEEN 0 AND amount + withheld),
                branch_id uuid,
                note text,
                entry_id uuid,
                UNIQUE (company_id, id),
                FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
                FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
                FOREIGN KEY (company_id, withholding_id) REFERENCES accounting.withholding (company_id, id),
                FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
                FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
            );
            CREATE UNIQUE INDEX %2$s_number ON accounting.%2$I (company_id, number) WHERE number <> 'Draft';
            CREATE INDEX ON accounting.%2$I (company_id, contact_id);
            CREATE TABLE accounting.%2$s_line (
                id uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id uuid NOT NULL REFERENCES platform.company,
                parent_id uuid NOT NULL,
                position integer NOT NULL,
                document_id uuid NOT NULL,
                amount numeric NOT NULL CHECK (amount > 0),
                FOREIGN KEY (company_id, parent_id) REFERENCES accounting.%2$I (company_id, id),
                FOREIGN KEY (company_id, document_id) REFERENCES accounting.%1$I (company_id, id)
            );
            CREATE INDEX ON accounting.%2$s_line (company_id, parent_id);
            $t$, doc, pay);
    END LOOP;
END $$;
CREATE TABLE accounting.transfer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL DEFAULT 'Draft',
    state      text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED', 'REVERSED')),
    date       date    NOT NULL,
    from_id    uuid    NOT NULL,
    to_id      uuid    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    fee        numeric CHECK (fee >= 0),
    reference  text,
    entry_id   uuid,
    UNIQUE (company_id, id),
    CHECK (from_id <> to_id),
    FOREIGN KEY (company_id, from_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
-- Money spent or received without an invoice or bill, such as petty cash and bank charges.
CREATE TABLE accounting.cash_entry (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    number         text    NOT NULL DEFAULT 'Draft',
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED', 'REVERSED')),
    direction      text    NOT NULL CHECK (direction IN ('SPENT', 'RECEIVED')),
    date           date    NOT NULL,
    bank_id        uuid    NOT NULL,
    account_id     uuid    NOT NULL,
    description    text    NOT NULL,
    amount         numeric NOT NULL CHECK (amount > 0),
    tax_group_id   uuid,
    cost_centre_id uuid,
    reference      text,
    entry_id       uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE accounting.payment_run (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL DEFAULT 'Draft',
    state      text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PAID')),
    date       date    NOT NULL,
    due_until  date    NOT NULL,
    account_id uuid    NOT NULL,
    method     text    CHECK (method IN ('CASH', 'BANK', 'CHEQUE', 'CARD', 'WALLET', 'OTHER')),
    total      numeric NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE TABLE accounting.payment_run_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    document_id uuid    NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    UNIQUE (company_id, parent_id, document_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.payment_run (company_id, id),
    FOREIGN KEY (company_id, document_id) REFERENCES accounting.bill (company_id, id)
);
CREATE INDEX ON accounting.entry_line (company_id, parent_id);

-- ---- bank statements
CREATE TABLE accounting.bank_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    account_id  uuid    NOT NULL,
    date        date    NOT NULL,
    description text    NOT NULL,
    reference   text,
    amount      numeric NOT NULL CHECK (amount <> 0),
    repeat      integer NOT NULL, -- 2 for the second identical line on one day, so importing a file twice adds nothing
    state       text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'MATCHED', 'LEFT_OUT')),
    entry_id    uuid,
    CHECK ((state = 'MATCHED') = (entry_id IS NOT NULL)),
    UNIQUE NULLS NOT DISTINCT (company_id, account_id, date, amount, description, reference, repeat),
    UNIQUE (company_id, account_id, entry_id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['account', 'cost_centre', 'item_accounts', 'withholding', 'entry', 'invoice', 'bill', 'receipt', 'supplier_payment', 'transfer', 'cash_entry', 'payment_run'] LOOP
        CALL platform.make_record_table(('accounting.' || name)::regclass);
        IF name NOT IN ('account', 'cost_centre', 'item_accounts', 'withholding') THEN
            EXECUTE format('CREATE INDEX ON accounting.%I USING gin (number platform.gin_trgm_ops)', name);
        END IF;
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'accounting' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('accounting.' || name)::regclass);
    END LOOP;
END $$;
-- Posted entries cannot be updated, so their history cannot be rewritten either.
REVOKE DELETE ON accounting.entry, accounting.tax_entry, accounting.open_item, accounting.settlement FROM modulyard_app;
REVOKE UPDATE ON accounting.tax_entry FROM modulyard_app;
