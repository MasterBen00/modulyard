-- Which organisation this one belongs to, such as a branch or a daughter company.
ALTER TABLE contacts.contact ADD COLUMN parent_id uuid;
ALTER TABLE contacts.contact ADD FOREIGN KEY (company_id, parent_id) REFERENCES contacts.contact (company_id, id);
CREATE INDEX ON contacts.contact (company_id, parent_id) WHERE parent_id IS NOT NULL;

-- How two contacts know each other. Read it from left to right: contact is kind of other.
CREATE TABLE contacts.relation (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    contact_id uuid NOT NULL,
    kind       text NOT NULL CHECK (btrim(kind) <> ''),
    other_id   uuid NOT NULL,
    since      date,
    until      date,
    note       text,
    UNIQUE (company_id, id),
    CHECK (until >= since),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, other_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('contacts.relation');
CALL platform.protect_company_table('contacts.relation');
CREATE INDEX ON contacts.relation (company_id, contact_id);
CREATE INDEX ON contacts.relation (company_id, other_id);
