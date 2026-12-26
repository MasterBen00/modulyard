-- Businesses that sell our goods on: who supplies whom, what they have left, and what they ask back.
CREATE TABLE sales.dealer (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    contact_id   uuid    NOT NULL,
    level        text    NOT NULL CHECK (level IN ('DISTRIBUTOR', 'DEALER', 'RETAILER')),
    above_id     uuid,
    area_id      uuid,
    report_every integer CHECK (report_every BETWEEN 1 AND 365),
    days_wanted  integer CHECK (days_wanted BETWEEN 1 AND 365),
    since        date,
    note         text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, above_id) REFERENCES sales.dealer (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES sales.area (company_id, id)
);
CALL platform.make_record_table('sales.dealer');
CALL platform.protect_company_table('sales.dealer');

CREATE TABLE sales.dealer_stock (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    dealer_id  uuid NOT NULL,
    date       date NOT NULL,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, dealer_id) REFERENCES sales.dealer (company_id, id)
);
CALL platform.make_record_table('sales.dealer_stock');
CALL platform.protect_company_table('sales.dealer_stock');
CREATE INDEX ON sales.dealer_stock (company_id, dealer_id, date);
CREATE TABLE sales.dealer_stock_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity >= 0),
    received   numeric CHECK (received >= 0), -- since the report before, from us or from the dealer above
    sold       numeric, -- worked out; empty on the first report
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.dealer_stock (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON sales.dealer_stock_line (company_id, parent_id);
CALL platform.protect_company_table('sales.dealer_stock_line');

CREATE TABLE sales.dealer_claim (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL,
    dealer_id  uuid    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('PRICE_DROP', 'DAMAGED', 'OFFER', 'WARRANTY', 'OTHER')),
    state      text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'ACCEPTED', 'REFUSED')),
    date       date    NOT NULL,
    note       text,
    answer     text,
    asked      numeric NOT NULL DEFAULT 0,
    agreed     numeric,
    credit_id  uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, dealer_id) REFERENCES sales.dealer (company_id, id)
);
CALL platform.make_record_table('sales.dealer_claim');
CALL platform.protect_company_table('sales.dealer_claim');
CREATE TABLE sales.dealer_claim_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    item_id     uuid,
    description text,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    each        numeric CHECK (each >= 0),
    agreed      numeric CHECK (agreed >= 0), -- how many of them we accept; empty for all
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.dealer_claim (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON sales.dealer_claim_line (company_id, parent_id);
CALL platform.protect_company_table('sales.dealer_claim_line');
