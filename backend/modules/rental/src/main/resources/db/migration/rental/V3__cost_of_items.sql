-- What an item cost, and what is paid to keep it, to see what each one earns.
ALTER TABLE rental.item ADD COLUMN paid numeric CHECK (paid >= 0);
ALTER TABLE rental.unit ADD COLUMN paid numeric CHECK (paid >= 0);
CREATE TABLE rental.upkeep (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid    NOT NULL,
    unit_id    uuid,
    date       date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount >= 0),
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES rental.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES rental.unit (company_id, id)
);
CALL platform.make_record_table('rental.upkeep');
CALL platform.protect_company_table('rental.upkeep');
CREATE INDEX ON rental.upkeep (company_id, item_id, date);
