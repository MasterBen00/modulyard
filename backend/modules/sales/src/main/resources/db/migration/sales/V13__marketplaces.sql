-- Orders from an online marketplace, and our stock numbers there.
CREATE TABLE sales.market (
    company_id   uuid PRIMARY KEY REFERENCES platform.company,
    contact_id   uuid        NOT NULL,
    warehouse_id uuid,
    stock        boolean     NOT NULL,
    since        timestamptz NOT NULL,
    token        uuid        NOT NULL,
    read_to      timestamptz,
    heard_at     timestamptz,
    problem      text,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('sales.market');

CREATE TABLE sales.market_order (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    number     text        NOT NULL,
    state      text        NOT NULL CHECK (state IN ('WAITING', 'PLACED', 'SENT', 'CANCELLED', 'FAILED')),
    problem    text,
    buyer      text,
    total      numeric,
    currency   text,
    ordered_at timestamptz,
    order_id   uuid,
    courier    text,
    tracking   text,
    told_at    timestamptz,
    content    text        NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id)
);
CREATE INDEX ON sales.market_order (company_id, order_id);
CALL platform.make_record_table('sales.market_order');
CALL platform.protect_company_table('sales.market_order');

-- When a marketplace uses another code than our item or its barcode.
CREATE TABLE sales.market_item (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    code       text NOT NULL,
    item_id    uuid NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE UNIQUE INDEX ON sales.market_item (company_id, lower(code));
CREATE INDEX ON sales.market_item (company_id, item_id);
CALL platform.make_record_table('sales.market_item');
CALL platform.protect_company_table('sales.market_item');
