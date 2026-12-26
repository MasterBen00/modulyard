-- Sets of requirements that somebody else wrote. The content is kept as it came, so a later version can say what changed.
CREATE TABLE risk.pack (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    code         text        NOT NULL,
    version      integer     NOT NULL CHECK (version > 0),
    content      jsonb       NOT NULL,
    installed_by uuid REFERENCES platform.app_user,
    installed_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, code)
);
CALL platform.protect_company_table('risk.pack');
CREATE TABLE risk.pack_rule (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    pack_id        uuid NOT NULL,
    key            text NOT NULL,
    requirement_id uuid NOT NULL,
    UNIQUE (company_id, pack_id, key),
    FOREIGN KEY (company_id, pack_id) REFERENCES risk.pack (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('risk.pack_rule');
