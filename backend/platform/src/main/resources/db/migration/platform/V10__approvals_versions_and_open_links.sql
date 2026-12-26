-- Who must say yes before something goes on. An empty condition does not matter.
CREATE TABLE platform.approval_rule (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL CHECK (btrim(name) <> ''),
    applies_to    text NOT NULL,
    above_amount  numeric CHECK (above_amount >= 0),
    above_percent numeric CHECK (above_percent >= 0),
    department_id uuid,
    category_id   uuid,
    approver_id   uuid    NOT NULL REFERENCES platform.app_user,
    own_ok        boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CALL platform.make_record_table('platform.approval_rule');
CREATE TABLE platform.approval (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    record_type  text        NOT NULL,
    record_id    uuid        NOT NULL,
    title        text        NOT NULL,
    approver_id  uuid        NOT NULL REFERENCES platform.app_user,
    requester_id uuid        REFERENCES platform.app_user,
    own_ok       boolean     NOT NULL,
    state        text        NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'APPROVED', 'REFUSED', 'DROPPED')),
    asked_at     timestamptz NOT NULL DEFAULT now(),
    decided_by   uuid        REFERENCES platform.app_user,
    decided_at   timestamptz,
    note         text,
    CHECK ((state IN ('APPROVED', 'REFUSED')) = (decided_by IS NOT NULL)),
    CONSTRAINT nobody_approves_their_own CHECK (own_ok OR decided_by IS NULL OR decided_by IS DISTINCT FROM requester_id)
);
CREATE INDEX ON platform.approval (company_id, record_type, record_id);
CREATE INDEX ON platform.approval (company_id, approver_id) WHERE state = 'WAITING';
-- How a document looked each time it was agreed on.
CREATE TABLE platform.record_version (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    number      integer     NOT NULL,
    content     jsonb       NOT NULL,
    user_id     uuid        REFERENCES platform.app_user,
    at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, record_type, record_id, number)
);
-- A page that someone outside the company can open with a secret address.
CREATE TABLE platform.open_link (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    token_hash  bytea       NOT NULL UNIQUE,
    made_by     uuid        REFERENCES platform.app_user,
    made_at     timestamptz NOT NULL DEFAULT now(),
    ends_at     timestamptz NOT NULL,
    seen_at     timestamptz
);
CREATE INDEX ON platform.open_link (company_id, record_type, record_id);
ALTER TABLE platform.record_comment ALTER COLUMN user_id DROP NOT NULL, ADD COLUMN guest text, ADD CHECK (user_id IS NOT NULL OR guest IS NOT NULL);
CALL platform.protect_company_table('platform.approval_rule');
CALL platform.protect_company_table('platform.approval');
CALL platform.protect_company_table('platform.record_version');
CALL platform.protect_company_table('platform.open_link');
