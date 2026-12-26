-- A contact that is another company of the same owner. Papers only go across while each side has named the other.
CREATE TABLE accounting.own_company (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid NOT NULL REFERENCES platform.company,
    contact_id       uuid NOT NULL,
    other_company_id uuid NOT NULL, -- no foreign key: in a copy to try things in this points at nothing, so nothing gets out
    other_name       text NOT NULL,
    UNIQUE (company_id, contact_id),
    UNIQUE (company_id, other_company_id),
    CHECK (other_company_id <> company_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('accounting.own_company');
