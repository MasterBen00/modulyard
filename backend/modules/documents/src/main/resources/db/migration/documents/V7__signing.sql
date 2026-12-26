-- Asking several people to sign one version of a document.
CREATE TABLE documents.signing (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    document_id uuid    NOT NULL,
    -- The version they sign. A newer version of the document changes nothing here.
    version_id  uuid,
    in_order    boolean NOT NULL DEFAULT false,
    ends_on     date    NOT NULL,
    message     text,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OUT', 'SIGNED', 'DECLINED', 'STOPPED', 'ENDED')),
    finished_on date,
    UNIQUE (company_id, id),
    CHECK (state = 'DRAFT' OR version_id IS NOT NULL),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id),
    FOREIGN KEY (company_id, version_id) REFERENCES documents.version (company_id, id)
);
CALL platform.make_record_table('documents.signing');
CALL platform.protect_company_table('documents.signing');
CREATE INDEX ON documents.signing (company_id, document_id);
CREATE TABLE documents.signing_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    email      text    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES documents.signing (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('documents.signing_person');
CREATE TABLE documents.signer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    signing_id uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    email      text    NOT NULL,
    token_hash bytea,
    state      text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'ASKED', 'SIGNED', 'DECLINED')),
    asked_at   timestamptz,
    opened_at  timestamptz,
    done_at    timestamptz,
    signed_as  text,
    reason     text,
    address    text, -- the network address the answer came from
    reminded   integer NOT NULL DEFAULT 0,
    CHECK ((state IN ('SIGNED', 'DECLINED')) = (done_at IS NOT NULL)),
    CHECK ((state = 'SIGNED') = (signed_as IS NOT NULL)),
    FOREIGN KEY (company_id, signing_id) REFERENCES documents.signing (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('documents.signer');
CREATE INDEX ON documents.signer (company_id, signing_id, position);
CREATE UNIQUE INDEX ON documents.signer (company_id, token_hash);
