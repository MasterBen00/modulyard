-- Other sellers in our store. We sell their goods to the customer, they send them, and we pay them less our commission.
CREATE TABLE website.market (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL UNIQUE REFERENCES platform.company,
    open       boolean NOT NULL DEFAULT false,
    percent    numeric NOT NULL DEFAULT 15 CHECK (percent BETWEEN 0 AND 100),
    hold_days  integer NOT NULL DEFAULT 14 CHECK (hold_days BETWEEN 0 AND 120),
    account_id uuid,
    unit_id    uuid,
    terms      text,
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CALL platform.protect_company_table('website.market');

CREATE TABLE website.seller (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    address    text NOT NULL CHECK (address ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    person     text NOT NULL,
    email      text NOT NULL,
    phone      text,
    about      text,
    message    text,
    percent    numeric CHECK (percent BETWEEN 0 AND 100),
    contact_id uuid,
    state      text NOT NULL CHECK (state IN ('WAITING', 'ACTIVE', 'STOPPED')),
    date       date NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, address),
    CHECK (state <> 'ACTIVE' OR contact_id IS NOT NULL),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('website.seller');
CALL platform.protect_company_table('website.seller');

ALTER TABLE website.product ADD COLUMN seller_id uuid;
ALTER TABLE website.product ADD FOREIGN KEY (company_id, seller_id) REFERENCES website.seller (company_id, id);
ALTER TABLE website.product ADD COLUMN seller_stock numeric CHECK (seller_stock >= 0);
CREATE INDEX ON website.product (company_id, seller_id) WHERE seller_id IS NOT NULL;

CREATE TABLE website.seller_payout (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    title      text    NOT NULL,
    seller_id  uuid    NOT NULL,
    date       date    NOT NULL,
    sales      numeric NOT NULL,
    commission numeric NOT NULL,
    taken      numeric NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    bill_id    uuid    NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, seller_id) REFERENCES website.seller (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id)
);
CALL platform.make_record_table('website.seller_payout');
CALL platform.protect_company_table('website.seller_payout');

-- What one seller has to send of one order. Amounts are without tax.
CREATE TABLE website.seller_order (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    title      text    NOT NULL,
    seller_id  uuid    NOT NULL,
    order_id   uuid    NOT NULL,
    date       date    NOT NULL,
    state      text    NOT NULL CHECK (state IN ('WAITING', 'TO_SEND', 'SENT', 'CANCELLED')),
    goods      text    NOT NULL,
    amount     numeric NOT NULL,
    percent    numeric NOT NULL,
    commission numeric NOT NULL,
    tracking   text,
    sent_on    date,
    payout_id  uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, order_id, seller_id),
    FOREIGN KEY (company_id, seller_id) REFERENCES website.seller (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES website.store_order (company_id, id),
    FOREIGN KEY (company_id, payout_id) REFERENCES website.seller_payout (company_id, id)
);
CREATE INDEX ON website.seller_order (company_id, seller_id, state);
CALL platform.make_record_table('website.seller_order');
CALL platform.protect_company_table('website.seller_order');
CREATE TABLE website.seller_order_item (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    part_id    uuid    NOT NULL,
    product_id uuid    NOT NULL,
    quantity   numeric NOT NULL,
    FOREIGN KEY (company_id, part_id) REFERENCES website.seller_order (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
CREATE INDEX ON website.seller_order_item (part_id);
CALL platform.protect_company_table('website.seller_order_item');

-- Something is wrong with goods of a seller. While it is open, this part is not paid out.
CREATE TABLE website.dispute (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    title      text NOT NULL,
    part_id    uuid NOT NULL,
    seller_id  uuid NOT NULL,
    date       date NOT NULL,
    problem    text NOT NULL,
    reply      text,
    decision   text,
    take_back  numeric CHECK (take_back >= 0),
    state      text NOT NULL CHECK (state IN ('OPEN', 'CLOSED')),
    payout_id  uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, part_id) REFERENCES website.seller_order (company_id, id),
    FOREIGN KEY (company_id, seller_id) REFERENCES website.seller (company_id, id),
    FOREIGN KEY (company_id, payout_id) REFERENCES website.seller_payout (company_id, id)
);
CALL platform.make_record_table('website.dispute');
CREATE UNIQUE INDEX dispute_open ON website.dispute (company_id, part_id) WHERE state = 'OPEN' AND archived_at IS NULL;
CALL platform.protect_company_table('website.dispute');
