-- A passkey belongs to a person, not to a company. Only its public half is here, so a copy of this table signs nobody in.
CREATE TABLE platform.passkey (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    user_id       uuid        NOT NULL REFERENCES platform.app_user ON DELETE CASCADE,
    credential_id bytea       NOT NULL UNIQUE,
    credential    bytea       NOT NULL,
    name          text        NOT NULL CHECK (btrim(name) <> ''),
    uses          bigint      NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    last_used_at  timestamptz
);
CREATE INDEX ON platform.passkey (user_id);
-- A question to a passkey is answered once. user_id is empty while somebody signs in.
CREATE TABLE platform.passkey_question (
    hash       bytea PRIMARY KEY,
    user_id    uuid REFERENCES platform.app_user ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);
