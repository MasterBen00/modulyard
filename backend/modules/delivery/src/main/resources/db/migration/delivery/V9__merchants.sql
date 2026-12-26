-- Shops that send parcels with us, what they pay, and the cash we collected for them.
CREATE TABLE delivery.merchant (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL,
    contact_id     uuid    NOT NULL,
    cash_percent   numeric NOT NULL DEFAULT 0 CHECK (cash_percent BETWEEN 0 AND 100),
    return_percent numeric NOT NULL DEFAULT 100 CHECK (return_percent BETWEEN 0 AND 100),
    pay_every      integer CHECK (pay_every BETWEEN 1 AND 90),
    pay_to         text,
    note           text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE delivery.merchant_charge (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    area_id    uuid,
    up_to_kg   numeric CHECK (up_to_kg > 0),
    charge     numeric NOT NULL CHECK (charge >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.merchant (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, area_id) REFERENCES delivery.area (company_id, id)
);
CREATE INDEX ON delivery.merchant_charge (parent_id);
CREATE TABLE delivery.payout (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    merchant_id uuid    NOT NULL,
    until_date  date    NOT NULL,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PAID')),
    cash        numeric NOT NULL DEFAULT 0,
    charges     numeric NOT NULL DEFAULT 0,
    net         numeric NOT NULL DEFAULT 0,
    paid_on     date,
    reference   text,
    note        text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'PAID') = (paid_on IS NOT NULL)),
    CHECK (net = cash - charges),
    FOREIGN KEY (company_id, merchant_id) REFERENCES delivery.merchant (company_id, id)
);
CREATE TABLE delivery.payout_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    job_id     uuid    NOT NULL,
    recipient  text    NOT NULL,
    ended      text    NOT NULL,
    cash       numeric NOT NULL,
    charge     numeric NOT NULL,
    net        numeric NOT NULL,
    -- A parcel is settled once.
    UNIQUE (company_id, job_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES delivery.payout (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id)
);
CREATE INDEX ON delivery.payout_line (parent_id);
ALTER TABLE delivery.job ADD COLUMN merchant_id uuid, ADD COLUMN merchant_ref text, ADD FOREIGN KEY (company_id, merchant_id) REFERENCES delivery.merchant (company_id, id);
CREATE INDEX ON delivery.job (merchant_id, state) WHERE merchant_id IS NOT NULL;
CALL platform.make_record_table('delivery.merchant');
CALL platform.make_record_table('delivery.payout');
CALL platform.protect_company_table('delivery.merchant');
CALL platform.protect_company_table('delivery.merchant_charge');
CALL platform.protect_company_table('delivery.payout');
CALL platform.protect_company_table('delivery.payout_line');
CREATE UNIQUE INDEX one_draft_payout ON delivery.payout (merchant_id) WHERE state = 'DRAFT' AND archived_at IS NULL;
