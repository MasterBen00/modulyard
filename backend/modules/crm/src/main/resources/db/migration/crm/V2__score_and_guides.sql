-- Points that say which leads to call first. The company chooses them.
CREATE TABLE crm.score_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    what        text    NOT NULL CHECK (what IN ('SOURCE', 'INTEREST', 'AREA', 'EMAIL', 'PHONE', 'ORGANISATION', 'VALUE', 'ACTIVE', 'SILENT')),
    source_id   uuid,
    interest_id uuid,
    area_id     uuid,
    number      numeric CHECK (number >= 0),
    points      integer NOT NULL CHECK (points BETWEEN -100 AND 100 AND points <> 0),
    UNIQUE (company_id, id),
    CHECK ((what = 'SOURCE') = (source_id IS NOT NULL) AND (what = 'INTEREST') = (interest_id IS NOT NULL) AND (what = 'AREA') = (area_id IS NOT NULL) AND (what IN ('VALUE', 'ACTIVE', 'SILENT')) = (number IS NOT NULL)),
    FOREIGN KEY (company_id, source_id) REFERENCES crm.source (company_id, id),
    FOREIGN KEY (company_id, interest_id) REFERENCES crm.interest (company_id, id),
    FOREIGN KEY (company_id, area_id) REFERENCES crm.area (company_id, id)
);
CALL platform.make_record_table('crm.score_rule');
CALL platform.protect_company_table('crm.score_rule');
ALTER TABLE crm.lead ADD score integer;
-- What a seller does and asks in this stage.
ALTER TABLE crm.stage ADD guide text;
