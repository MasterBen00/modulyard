-- Others who worked on a deal, and the part of it that counts for their target. The rest is the owner's.
CREATE TABLE crm.deal_share (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    percent    numeric NOT NULL CHECK (percent > 0 AND percent <= 100),
    FOREIGN KEY (company_id, parent_id) REFERENCES crm.deal (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('crm.deal_share');
CREATE INDEX ON crm.deal_share (company_id, parent_id);
CREATE INDEX ON crm.deal_share (company_id, person_id);
