-- What an agent gets for finding a tenant.
CREATE TABLE property.agent_fee (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    contact_id uuid    NOT NULL,
    lease_id   uuid    NOT NULL,
    bill_id    uuid,
    name       text    NOT NULL,
    basis      text    NOT NULL CHECK (basis IN ('MONTHS', 'PERCENT', 'FIXED')),
    value      numeric NOT NULL CHECK (value > 0),
    amount     numeric NOT NULL CHECK (amount > 0),
    state      text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'BILLED')),
    note       text,
    UNIQUE (company_id, id),
    CHECK ((state = 'BILLED') = (bill_id IS NOT NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id)
);
CALL platform.make_record_table('property.agent_fee');
CALL platform.protect_company_table('property.agent_fee');
CREATE INDEX ON property.agent_fee (company_id, lease_id);
