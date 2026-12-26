-- Goods kept for a customer who pays bit by bit. The money is a credit of the customer in the books until they collect.
CREATE TABLE pos.layaway (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    state        text    NOT NULL CHECK (state IN ('OPEN', 'COLLECTED', 'CANCELLED')),
    contact_id   uuid    NOT NULL,
    till_id      uuid    NOT NULL,
    cashier_id   uuid    NOT NULL,
    date         date    NOT NULL,
    keep_until   date    NOT NULL,
    tax_included boolean NOT NULL,
    total        numeric NOT NULL CHECK (total > 0),
    paid         numeric NOT NULL DEFAULT 0 CHECK (paid >= 0),
    sale_id      uuid,
    note         text,
    client_key   text    NOT NULL,
    goods_type   text,
    goods_id     uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    UNIQUE (company_id, client_key),
    CHECK ((state = 'COLLECTED') = (sale_id IS NOT NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, till_id) REFERENCES pos.till (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, sale_id) REFERENCES pos.sale (company_id, id)
);
CREATE INDEX ON pos.layaway (company_id, contact_id);
CREATE INDEX ON pos.layaway (company_id, goods_id);
CREATE TABLE pos.layaway_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    item_id     uuid    NOT NULL,
    unit_id     uuid    NOT NULL,
    description text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    price       numeric NOT NULL CHECK (price >= 0),
    list_price  numeric,
    discount    numeric CHECK (discount BETWEEN 0 AND 100),
    note        text,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.layaway (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE INDEX ON pos.layaway_line (company_id, parent_id);
-- Money taken for it, or given back when the amount is below zero.
CREATE TABLE pos.deposit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    layaway_id uuid        NOT NULL,
    shift_id   uuid        NOT NULL,
    cashier_id uuid        NOT NULL,
    method_id  uuid        NOT NULL,
    amount     numeric     NOT NULL CHECK (amount <> 0),
    reference  text,
    client_key text        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, client_key),
    FOREIGN KEY (company_id, layaway_id) REFERENCES pos.layaway (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id),
    FOREIGN KEY (company_id, method_id) REFERENCES pos.method (company_id, id)
);
CREATE INDEX ON pos.deposit (company_id, layaway_id);
CREATE INDEX ON pos.deposit (company_id, shift_id);
CALL platform.make_record_table('pos.layaway');
CALL platform.protect_company_table('pos.layaway');
CALL platform.protect_company_table('pos.layaway_line');
CALL platform.protect_company_table('pos.deposit');
