-- A saved report that stands on a page outside the app. "sealed" is the secret that signs addresses for one record; the name keeps it out of what-if copies.
CREATE TABLE reports.outside_chart (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    saved_id   uuid        NOT NULL,
    title      text        NOT NULL,
    code       text        NOT NULL,
    sealed     text        NOT NULL,
    per_field  text,
    in_portal  boolean     NOT NULL DEFAULT false,
    made_by    uuid        NOT NULL REFERENCES platform.app_user,
    made_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, code),
    CHECK (NOT in_portal OR per_field IS NOT NULL),
    FOREIGN KEY (company_id, saved_id) REFERENCES reports.saved_report (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('reports.outside_chart');
