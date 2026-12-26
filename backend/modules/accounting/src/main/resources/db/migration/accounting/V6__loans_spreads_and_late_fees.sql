-- Money borrowed or lent, with its plan. The lines are the plan; a line with paid_on is in the books.
CREATE TABLE accounting.loan (
    id                  uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id          uuid    NOT NULL REFERENCES platform.company,
    name                text    NOT NULL CHECK (btrim(name) <> ''),
    direction           text    NOT NULL CHECK (direction IN ('BORROWED', 'LENT')),
    contact_id          uuid,
    state               text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING', 'DONE')),
    amount              numeric NOT NULL CHECK (amount > 0),
    percent             numeric NOT NULL CHECK (percent BETWEEN 0 AND 100),
    method              text    NOT NULL CHECK (method IN ('EQUAL', 'PRINCIPAL', 'INTEREST')),
    starts_on           date    NOT NULL,
    first_on            date    NOT NULL,
    payments            integer NOT NULL CHECK (payments BETWEEN 1 AND 600),
    bank_id             uuid    NOT NULL,
    loan_account_id     uuid    NOT NULL,
    interest_account_id uuid,
    in_books            boolean NOT NULL DEFAULT false,
    post                boolean NOT NULL DEFAULT false,
    balance             numeric NOT NULL DEFAULT 0 CHECK (balance >= 0),
    next_on             date,
    entry_id            uuid,
    note                text,
    UNIQUE (company_id, id),
    CHECK (first_on > starts_on),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, loan_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, interest_account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE accounting.loan_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    payment    numeric NOT NULL,
    principal  numeric NOT NULL,
    interest   numeric NOT NULL,
    rest       numeric NOT NULL,
    paid_on    date,
    entry_id   uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.loan (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE INDEX ON accounting.loan_line (company_id, parent_id);

-- A cost or income that belongs to several months, such as a year of insurance.
CREATE TABLE accounting.spread (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    kind           text    NOT NULL CHECK (kind IN ('COST', 'INCOME')),
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING', 'DONE')),
    amount         numeric NOT NULL CHECK (amount > 0),
    account_id     uuid    NOT NULL,
    waiting_id     uuid,
    cost_centre_id uuid,
    date           date    NOT NULL,
    starts_on      date    NOT NULL,
    months         integer NOT NULL CHECK (months BETWEEN 1 AND 240),
    is_waiting     boolean NOT NULL DEFAULT false,
    invoice_id     uuid,
    bill_id        uuid,
    balance        numeric NOT NULL DEFAULT 0 CHECK (balance >= 0),
    next_on        date,
    entry_id       uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, waiting_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE accounting.spread_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    amount     numeric NOT NULL,
    entry_id   uuid,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.spread (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE INDEX ON accounting.spread_line (company_id, parent_id);

-- A percent of what is still open, each month an invoice stays late. Empty means no fee.
ALTER TABLE accounting.settings
    ADD late_fee_percent numeric CHECK (late_fee_percent > 0 AND late_fee_percent <= 100),
    ADD late_fee_days    integer NOT NULL DEFAULT 0 CHECK (late_fee_days BETWEEN 0 AND 365),
    ADD late_fee_post    boolean NOT NULL DEFAULT false;
CREATE TABLE accounting.late_fee (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    open_item_id uuid    NOT NULL,
    month        integer NOT NULL,
    invoice_id   uuid    NOT NULL,
    -- Two starts on one day charge once
    UNIQUE (company_id, open_item_id, month),
    FOREIGN KEY (company_id, open_item_id) REFERENCES accounting.open_item (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CALL platform.make_record_table('accounting.loan');
CALL platform.make_record_table('accounting.spread');
CREATE INDEX ON accounting.loan (company_id, next_on) WHERE state = 'RUNNING';
CREATE INDEX ON accounting.spread (company_id, next_on) WHERE state = 'RUNNING';
CALL platform.protect_company_table('accounting.loan');
CALL platform.protect_company_table('accounting.loan_line');
CALL platform.protect_company_table('accounting.spread');
CALL platform.protect_company_table('accounting.spread_line');
CALL platform.protect_company_table('accounting.late_fee');
