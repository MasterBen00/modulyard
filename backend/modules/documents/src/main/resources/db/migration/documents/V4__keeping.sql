-- How long documents of a type are kept, and a hold that stops anybody deleting one, for example during a court case.
ALTER TABLE documents.type ADD COLUMN keep_months integer CHECK (keep_months BETWEEN 1 AND 1200),
                           ADD COLUMN after_keeping text NOT NULL DEFAULT 'STAY' CHECK (after_keeping IN ('STAY', 'ASK', 'BIN'));
ALTER TABLE documents.document ADD COLUMN held_because text CHECK (btrim(held_because) <> ''), ADD COLUMN held_by uuid REFERENCES platform.app_user, ADD COLUMN held_at timestamptz,
                               ADD CHECK ((held_because IS NULL) = (held_by IS NULL) AND (held_by IS NULL) = (held_at IS NULL));
ALTER TABLE documents.reminder DROP CONSTRAINT reminder_kind_check, ADD CHECK (kind IN ('SOON', 'EXPIRED', 'KEPT'));
