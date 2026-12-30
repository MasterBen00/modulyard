CREATE TABLE risk.transaction_hold (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL,
    record_type text NOT NULL CHECK (record_type = 'sales.order'),
    record_id text NOT NULL CHECK (record_id::uuid IS NOT NULL),
    reason text NOT NULL CHECK (btrim(reason) <> ''),
    released_at timestamptz,
    released_by_id uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    CHECK ((released_at IS NULL) = (released_by_id IS NULL))
);
CALL platform.make_record_table('risk.transaction_hold');
CALL platform.protect_company_table('risk.transaction_hold');
CREATE INDEX ON risk.transaction_hold (company_id, record_type, record_id) WHERE released_at IS NULL AND archived_at IS NULL;

ALTER TABLE risk.exception ADD COLUMN transaction_hold_id uuid,
    ADD FOREIGN KEY (company_id, transaction_hold_id) REFERENCES risk.transaction_hold (company_id, id);
CREATE INDEX ON risk.exception (company_id, transaction_hold_id) WHERE transaction_hold_id IS NOT NULL;
