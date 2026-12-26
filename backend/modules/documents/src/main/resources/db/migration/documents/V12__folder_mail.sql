-- Folders that take files by email. Whoever knows the code can send, so it is long and can be made anew.
CREATE TABLE documents.folder_mail (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    folder_id   uuid        NOT NULL,
    code        text        NOT NULL,
    made_by     uuid        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, folder_id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, folder_id) REFERENCES documents.folder (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('documents.folder_mail');
