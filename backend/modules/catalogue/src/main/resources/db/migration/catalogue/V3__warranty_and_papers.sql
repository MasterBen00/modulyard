ALTER TABLE catalogue.item ADD COLUMN warranty_months integer CHECK (warranty_months BETWEEN 0 AND 1200);
ALTER TABLE catalogue.item ADD COLUMN warranty_terms text;
-- What to sell instead, once this one is no longer made.
ALTER TABLE catalogue.item ADD COLUMN replaced_by_id uuid;
ALTER TABLE catalogue.item ADD FOREIGN KEY (company_id, replaced_by_id) REFERENCES catalogue.item (company_id, id);
-- Certificates and other papers. The file itself is under Files on the item.
CREATE TABLE catalogue.item_paper (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    number      text,
    issuer      text,
    valid_until date,
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.item (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('catalogue.item_paper');
CREATE INDEX ON catalogue.item_paper (company_id, parent_id);
CREATE INDEX ON catalogue.item_paper (company_id, valid_until) WHERE valid_until IS NOT NULL;
