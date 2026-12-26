-- A page for the client of a project, behind a secret address. It shows only what was chosen for them.
ALTER TABLE projects.project ADD COLUMN client_key text UNIQUE;
ALTER TABLE projects.task ADD COLUMN client_sees boolean NOT NULL DEFAULT false, ADD COLUMN client_text text,
    ADD COLUMN client_answer text CHECK (client_answer IN ('ASKED', 'YES', 'CHANGES')), ADD COLUMN client_note text;
CREATE TABLE projects.client_file (
    company_id uuid NOT NULL REFERENCES platform.company,
    task_id    uuid NOT NULL,
    file_id    uuid NOT NULL,
    PRIMARY KEY (company_id, task_id, file_id),
    FOREIGN KEY (company_id, task_id) REFERENCES projects.task (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('projects.client_file');
