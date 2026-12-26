-- Things that are not sent: files to download, and gift cards. The files are those attached to the record.
CREATE TABLE website.download (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid    NOT NULL,
    days       integer CHECK (days BETWEEN 1 AND 3650),
    most       integer CHECK (most BETWEEN 1 AND 1000),
    about      text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('website.download');
CALL platform.protect_company_table('website.download');
CREATE INDEX ON website.download (company_id, item_id);
CREATE TABLE website.downloaded (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    order_id   uuid    NOT NULL,
    file_id    uuid    NOT NULL,
    times      integer NOT NULL,
    last_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, order_id, file_id),
    FOREIGN KEY (company_id, order_id) REFERENCES website.store_order (company_id, id)
);
CALL platform.protect_company_table('website.downloaded');
-- The cards a customer bought with an order.
CREATE TABLE website.order_card (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    order_id   uuid    NOT NULL,
    code       text    NOT NULL,
    value      numeric NOT NULL CHECK (value > 0),
    expires_on date,
    FOREIGN KEY (company_id, order_id) REFERENCES website.store_order (company_id, id)
);
CALL platform.protect_company_table('website.order_card');
CREATE INDEX ON website.order_card (company_id, order_id);
ALTER TABLE website.cart ADD COLUMN gift_code text;
ALTER TABLE website.store_order ADD COLUMN gift_code text, ADD COLUMN gift_amount numeric CHECK (gift_amount > 0), ADD COLUMN gift_entry_id uuid, ADD COLUMN no_parcel boolean NOT NULL DEFAULT false, ADD CHECK (num_nonnulls(gift_code, gift_amount) IN (0, 2));
