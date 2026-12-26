-- Gift cards, points for regular customers and discount codes.
ALTER TABLE pos.settings
    ADD COLUMN gift_item_id uuid,
    ADD COLUMN gift_months  integer CHECK (gift_months BETWEEN 1 AND 120),
    ADD COLUMN points_per   numeric CHECK (points_per > 0),  -- this much spent gives one point
    ADD COLUMN point_value  numeric CHECK (point_value > 0), -- what one point pays
    ADD FOREIGN KEY (company_id, gift_item_id) REFERENCES catalogue.item (company_id, id);
ALTER TABLE pos.method DROP CONSTRAINT method_kind_check, DROP CONSTRAINT method_check;
ALTER TABLE pos.method ADD CONSTRAINT method_kind_check CHECK (kind IN ('CASH', 'CARD', 'WALLET', 'ACCOUNT', 'CREDIT', 'GIFT', 'POINTS')),
    ADD CONSTRAINT method_check CHECK ((account_id IS NOT NULL) = (kind IN ('CARD', 'WALLET', 'GIFT', 'POINTS')));
CREATE TABLE pos.coupon (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    code         text    NOT NULL CHECK (code ~ '^[A-Z0-9-]{2,20}$'),
    percent      numeric NOT NULL CHECK (percent > 0 AND percent < 100),
    starts_on    date,
    ends_on      date,
    minimum      numeric CHECK (minimum > 0),
    most_uses    integer CHECK (most_uses > 0),
    one_each     boolean NOT NULL DEFAULT false,
    uses         integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code)
);
CREATE TABLE pos.gift_card (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    code        text    NOT NULL,
    value       numeric NOT NULL CHECK (value > 0),
    balance     numeric NOT NULL CHECK (balance >= 0),
    sold_on     date    NOT NULL,
    expires_on  date,
    blocked     boolean NOT NULL DEFAULT false,
    contact_id  uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE pos.gift_move (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    sale_id    uuid    NOT NULL,
    date       date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount <> 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.gift_card (company_id, id),
    FOREIGN KEY (company_id, sale_id) REFERENCES pos.sale (company_id, id)
);
CREATE INDEX ON pos.gift_move (company_id, parent_id);
CREATE TABLE pos.point (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    contact_id uuid    NOT NULL,
    sale_id    uuid    NOT NULL,
    date       date    NOT NULL,
    earned     integer NOT NULL DEFAULT 0, -- below zero when goods came back
    used       integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, sale_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, sale_id) REFERENCES pos.sale (company_id, id)
);
CREATE INDEX ON pos.point (company_id, contact_id);
ALTER TABLE pos.sale ADD COLUMN coupon_id uuid, ADD FOREIGN KEY (company_id, coupon_id) REFERENCES pos.coupon (company_id, id);
CREATE INDEX ON pos.sale (company_id, coupon_id) WHERE coupon_id IS NOT NULL;
ALTER TABLE pos.sale_line ADD COLUMN card_code text;
CALL platform.make_record_table('pos.coupon');
CALL platform.make_record_table('pos.gift_card');
CALL platform.protect_company_table('pos.coupon');
CALL platform.protect_company_table('pos.gift_card');
CALL platform.protect_company_table('pos.gift_move');
CALL platform.protect_company_table('pos.point');
