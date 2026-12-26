-- Units a customer paid for ahead. Usage above what the plan includes is taken from them first, the ones that end soonest before the others.
CREATE TABLE subscriptions.credit (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    name            text    NOT NULL,
    subscription_id uuid    NOT NULL,
    unit            text    NOT NULL CHECK (btrim(unit) <> ''),
    quantity        numeric NOT NULL CHECK (quantity > 0),
    price           numeric NOT NULL DEFAULT 0 CHECK (price >= 0), -- before tax, for all of it
    state           text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'USED', 'ENDED')),
    sold_on         date,
    ends_on         date,
    remaining       numeric NOT NULL DEFAULT 0 CHECK (remaining >= 0 AND remaining <= quantity),
    earned          numeric NOT NULL DEFAULT 0 CHECK (earned >= 0 AND earned <= price), -- the part of the price that counts as income
    invoice_id      uuid,
    note            text,
    UNIQUE (company_id, id),
    CHECK (state = 'DRAFT' OR sold_on IS NOT NULL),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CALL platform.make_record_table('subscriptions.credit');
CALL platform.protect_company_table('subscriptions.credit');
CREATE INDEX ON subscriptions.credit (company_id, subscription_id) WHERE state = 'ACTIVE';
CREATE TABLE subscriptions.credit_use (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    credit_id  uuid    NOT NULL,
    bill_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, credit_id) REFERENCES subscriptions.credit (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES subscriptions.bill (company_id, id)
);
CALL platform.protect_company_table('subscriptions.credit_use');
CREATE INDEX ON subscriptions.credit_use (company_id, credit_id);
CREATE INDEX ON subscriptions.credit_use (company_id, bill_id);
ALTER TABLE subscriptions.bill_line DROP CONSTRAINT bill_line_kind_check;
ALTER TABLE subscriptions.bill_line ADD CONSTRAINT bill_line_kind_check CHECK (kind IN ('TIME', 'COUPON', 'CREDIT', 'USAGE', 'SETUP', 'PREPAID'));
