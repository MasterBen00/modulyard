-- A link by which somebody without an account puts files in one folder. They see nothing of what is in it.
CREATE TABLE documents.file_request (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    folder_id  uuid        NOT NULL,
    label      text        NOT NULL CHECK (btrim(label) <> '' AND length(label) <= 200),
    message    text CHECK (length(message) <= 2000),
    most       integer     NOT NULL CHECK (most BETWEEN 1 AND 100),
    received   integer     NOT NULL DEFAULT 0 CHECK (received BETWEEN 0 AND most),
    token_hash bytea       NOT NULL UNIQUE,
    made_by    uuid        NOT NULL REFERENCES platform.app_user,
    made_at    timestamptz NOT NULL DEFAULT now(),
    ends_at    timestamptz NOT NULL,
    stopped_at timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, folder_id) REFERENCES documents.folder (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON documents.file_request (company_id, folder_id);
CALL platform.protect_company_table('documents.file_request');
