-- One paper or picture that shows several requirements are met. The files hang on the record.
CREATE TABLE risk.paper (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    assignee_id uuid REFERENCES platform.app_user,
    valid_until date,
    note        text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('risk.paper');
CALL platform.protect_company_table('risk.paper');
CREATE TABLE risk.paper_requirement (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    parent_id      uuid    NOT NULL,
    position       integer NOT NULL,
    requirement_id uuid    NOT NULL,
    part           text,
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.paper (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);
CALL platform.protect_company_table('risk.paper_requirement');
CREATE INDEX ON risk.paper_requirement (company_id, requirement_id);
-- We look at a supplier, or a buyer looks at us.
ALTER TABLE risk.audit ADD COLUMN kind text NOT NULL DEFAULT 'INTERNAL' CHECK (kind IN ('INTERNAL', 'SUPPLIER', 'BUYER'));
ALTER TABLE risk.audit ADD COLUMN contact_id uuid;
ALTER TABLE risk.audit ADD FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id);
ALTER TABLE risk.audit ADD CONSTRAINT others_have_a_name CHECK (kind = 'INTERNAL' OR contact_id IS NOT NULL);
CREATE INDEX ON risk.audit (company_id, contact_id) WHERE contact_id IS NOT NULL;
