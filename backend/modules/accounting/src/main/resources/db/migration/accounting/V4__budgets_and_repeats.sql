-- What the company plans to earn and spend in a period, for each account.
CREATE TABLE accounting.budget (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    name           text NOT NULL CHECK (btrim(name) <> ''),
    starts_on      date NOT NULL,
    ends_on        date NOT NULL,
    cost_centre_id uuid,
    note           text,
    UNIQUE (company_id, id),
    CHECK (ends_on > starts_on),
    FOREIGN KEY (company_id, cost_centre_id) REFERENCES accounting.cost_centre (company_id, id)
);
CREATE TABLE accounting.budget_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    account_id uuid    NOT NULL,
    amount     numeric NOT NULL CHECK (amount >= 0),
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.budget (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CREATE INDEX ON accounting.budget_line (company_id, parent_id);

-- Makes the same invoice, bill or entry again and again.
CREATE TABLE accounting.repeat (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    invoice_id uuid,
    bill_id    uuid,
    entry_id   uuid,
    every      text    NOT NULL CHECK (every IN ('WEEK', 'MONTH', 'QUARTER', 'HALF_YEAR', 'YEAR')),
    starts_on  date    NOT NULL,
    ends_on    date,
    post       boolean NOT NULL DEFAULT false,
    last_on    date,
    next_on    date,
    UNIQUE (company_id, id),
    CHECK (num_nonnulls(invoice_id, bill_id, entry_id) = 1),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE accounting.repeat_made (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    invoice_id uuid,
    bill_id    uuid,
    entry_id   uuid,
    -- Two starts on one day make one document
    UNIQUE (company_id, parent_id, date),
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.repeat (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.make_record_table('accounting.budget');
CALL platform.make_record_table('accounting.repeat');
CREATE INDEX ON accounting.repeat (company_id, next_on) WHERE archived_at IS NULL;
CALL platform.protect_company_table('accounting.budget');
CALL platform.protect_company_table('accounting.budget_line');
CALL platform.protect_company_table('accounting.repeat');
CALL platform.protect_company_table('accounting.repeat_made');
