-- Why a product is made differently from now on, and who agreed.
CREATE TABLE manufacturing.engineering_change (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    list_id      uuid    NOT NULL,
    reason       text    NOT NULL CHECK (reason IN ('SAFETY', 'QUALITY', 'COST', 'SUPPLY', 'CUSTOMER', 'OTHER')),
    why          text    NOT NULL,
    starts_on    date,
    old_parts    text    NOT NULL DEFAULT 'USE_UP' CHECK (old_parts IN ('USE_UP', 'STOP', 'REWORK')),
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'DONE', 'CANCELLED')),
    list_version integer, -- of the draft that was sent for approval
    decided_on   date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, list_id) REFERENCES manufacturing.material_list (company_id, id)
);
CALL platform.make_record_table('manufacturing.engineering_change');
CALL platform.protect_company_table('manufacturing.engineering_change');
CREATE UNIQUE INDEX one_change_for_each_version ON manufacturing.engineering_change (company_id, list_id) WHERE state <> 'CANCELLED' AND archived_at IS NULL;
ALTER TABLE manufacturing.settings ADD COLUMN changes_needed boolean NOT NULL DEFAULT false;
