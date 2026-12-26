-- Where on the pages somebody signs, a code told by phone, and the finished paper with its history.
ALTER TABLE documents.signing ADD COLUMN sealed_id uuid, ADD COLUMN sealed_sha256 bytea, ADD COLUMN sealed_check text;
CREATE UNIQUE INDEX ON documents.signing (company_id, sealed_check);
ALTER TABLE documents.signing_person ADD COLUMN code text;
ALTER TABLE documents.signer ADD COLUMN code text, ADD COLUMN tries integer NOT NULL DEFAULT 0, ADD COLUMN passed bytea[] NOT NULL DEFAULT '{}', ADD COLUMN drawing bytea, ADD COLUMN answers jsonb;
CREATE TABLE documents.signing_field (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    signing_id uuid    NOT NULL,
    version_id uuid    NOT NULL,
    email      text    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('SIGNATURE', 'NAME', 'DATE', 'TEXT', 'TICK')),
    label      text,
    needed     boolean NOT NULL DEFAULT true,
    page       integer NOT NULL CHECK (page > 0),
    -- Parts of the page as it is shown, from its top left corner.
    x          numeric NOT NULL CHECK (x >= 0),
    y          numeric NOT NULL CHECK (y >= 0),
    width      numeric NOT NULL CHECK (width > 0 AND x + width <= 1),
    height     numeric NOT NULL CHECK (height > 0 AND y + height <= 1),
    FOREIGN KEY (company_id, signing_id) REFERENCES documents.signing (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, version_id) REFERENCES documents.version (company_id, id)
);
CALL platform.protect_company_table('documents.signing_field');
CREATE INDEX ON documents.signing_field (company_id, signing_id);
