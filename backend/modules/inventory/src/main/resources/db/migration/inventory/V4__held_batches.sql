-- A batch that must not leave: held until somebody has looked at it, or called back from customers.
ALTER TABLE inventory.lot ADD COLUMN state text NOT NULL DEFAULT 'FINE' CHECK (state IN ('FINE', 'HELD', 'RECALLED')), ADD COLUMN hold_reason text, ADD CHECK (state = 'FINE' OR hold_reason IS NOT NULL);

-- Whom we told about a batch that came back, and what we wrote.
CREATE TABLE inventory.recall_notice (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    lot_id     uuid        NOT NULL,
    contact_id uuid        NOT NULL,
    message    text        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    made_by    uuid REFERENCES platform.app_user,
    FOREIGN KEY (company_id, lot_id) REFERENCES inventory.lot (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON inventory.recall_notice (company_id, lot_id);
CALL platform.protect_company_table('inventory.recall_notice');
REVOKE UPDATE, DELETE ON inventory.recall_notice FROM modulyard_app;
