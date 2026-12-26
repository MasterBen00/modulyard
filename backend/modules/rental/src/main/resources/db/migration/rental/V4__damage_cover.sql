-- The customer pays a little more, and at most a fixed part when something breaks.
CREATE TABLE rental.cover (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    percent    numeric NOT NULL CHECK (percent > 0 AND percent <= 100),
    most       numeric NOT NULL CHECK (most >= 0),
    missing    boolean NOT NULL DEFAULT false,
    about      text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('rental.cover');
CALL platform.protect_company_table('rental.cover');
ALTER TABLE rental.contract ADD COLUMN cover_id uuid;
ALTER TABLE rental.contract ADD COLUMN cover_price numeric CHECK (cover_price >= 0);
-- The cover as it was when the quote was saved. A later change of the cover changes no contract.
ALTER TABLE rental.contract ADD COLUMN cover_terms jsonb;
ALTER TABLE rental.contract ADD FOREIGN KEY (company_id, cover_id) REFERENCES rental.cover (company_id, id);
CREATE INDEX ON rental.contract (company_id, cover_id) WHERE cover_id IS NOT NULL;
ALTER TABLE rental.damage ADD COLUMN cover_lost boolean NOT NULL DEFAULT false;
ALTER TABLE rental.charge DROP CONSTRAINT charge_kind_check;
ALTER TABLE rental.charge ADD CONSTRAINT charge_kind_check CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'METER', 'FUEL', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER', 'COVER'));
