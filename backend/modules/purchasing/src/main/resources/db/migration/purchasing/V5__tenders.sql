-- Suppliers send a price that nobody reads before the closing time.
CREATE TABLE purchasing.tender (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    number       text        NOT NULL,
    name         text        NOT NULL CHECK (btrim(name) <> ''),
    about        text,
    state        text        NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING', 'OPENED', 'AWARDED', 'CANCELLED')),
    closes_at    timestamptz NOT NULL,
    price_weight integer     NOT NULL CHECK (price_weight BETWEEN 0 AND 100),
    opened_at    timestamptz,
    opened_by_id uuid REFERENCES platform.app_user,
    winner_id    uuid,
    awarded_on   date,
    award_reason text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'AWARDED') = (winner_id IS NOT NULL)),
    FOREIGN KEY (company_id, winner_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE purchasing.tender_point (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    weight     integer NOT NULL CHECK (weight BETWEEN 1 AND 100),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.tender (company_id, id) ON DELETE CASCADE
);
CREATE TABLE purchasing.tender_bid (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    tender_id   uuid        NOT NULL,
    supplier_id uuid        NOT NULL,
    -- Encrypted until the bids are opened. Then the amount and the terms are written beside it.
    sealed      bytea       NOT NULL,
    amount      numeric CHECK (amount > 0),
    terms       text,
    received_at timestamptz NOT NULL DEFAULT now(),
    entered_by  uuid        NOT NULL REFERENCES platform.app_user,
    -- For each point of the tender, 0 to 100.
    points      jsonb       NOT NULL DEFAULT '{}',
    UNIQUE (company_id, id),
    UNIQUE (company_id, tender_id, supplier_id),
    FOREIGN KEY (company_id, tender_id) REFERENCES purchasing.tender (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON purchasing.tender_point (company_id, parent_id);
CALL platform.make_record_table('purchasing.tender');
CALL platform.protect_company_table('purchasing.tender');
CALL platform.protect_company_table('purchasing.tender_point');
CALL platform.protect_company_table('purchasing.tender_bid');
