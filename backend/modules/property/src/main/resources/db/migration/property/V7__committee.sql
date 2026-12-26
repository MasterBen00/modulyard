-- Who speaks for the owners of a building, and from when to when.
CREATE TABLE property.committee (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    property_id uuid NOT NULL,
    meeting_id  uuid,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    starts_on   date NOT NULL,
    ends_on     date,
    note        text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, meeting_id) REFERENCES property.meeting (company_id, id)
);
CALL platform.make_record_table('property.committee');
CALL platform.protect_company_table('property.committee');
CREATE TABLE property.committee_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    contact_id uuid    NOT NULL,
    role       text    NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('CHAIR', 'WRITES', 'TREASURER', 'MEMBER')),
    left_on    date,
    FOREIGN KEY (company_id, parent_id) REFERENCES property.committee (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('property.committee_person');
CREATE INDEX ON property.committee_person (company_id, contact_id);
