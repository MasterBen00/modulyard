-- A shop pays a part of what it sells above an amount each month, next to its fixed rent.
ALTER TABLE property.lease ADD COLUMN sales_percent numeric CHECK (sales_percent > 0 AND sales_percent <= 100);
ALTER TABLE property.lease ADD COLUMN sales_free numeric NOT NULL DEFAULT 0 CHECK (sales_free >= 0);
CREATE TABLE property.shop_sales (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    lease_id   uuid    NOT NULL,
    charge_id  uuid,
    name       text    NOT NULL,
    from_date  date    NOT NULL,
    to_date    date    NOT NULL,
    sales      numeric NOT NULL CHECK (sales >= 0),
    rent       numeric NOT NULL CHECK (rent >= 0),
    state      text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CHARGED')),
    note       text,
    UNIQUE (company_id, id),
    CHECK (to_date > from_date),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, charge_id) REFERENCES property.charge (company_id, id)
);
CALL platform.make_record_table('property.shop_sales');
CALL platform.protect_company_table('property.shop_sales');
CREATE INDEX ON property.shop_sales (company_id, lease_id, from_date);
