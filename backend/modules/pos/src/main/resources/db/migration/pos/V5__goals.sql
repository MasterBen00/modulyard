-- What a cashier should sell in some days, before tax.
CREATE TABLE pos.goal (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    cashier_id uuid    NOT NULL,
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL CHECK (ends_on >= starts_on),
    amount     numeric NOT NULL CHECK (amount > 0),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, cashier_id) REFERENCES pos.cashier (company_id, id)
);
CREATE INDEX ON pos.goal (company_id, cashier_id);
CALL platform.make_record_table('pos.goal');
CALL platform.protect_company_table('pos.goal');
