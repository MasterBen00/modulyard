-- Somebody watched the learner do it, and signs whether it was right. A line is never changed.
CREATE TABLE learning.practice (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    enrolment_id uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    passed       boolean     NOT NULL,
    note         text CHECK (length(note) <= 2000),
    signed_by    uuid        NOT NULL REFERENCES platform.app_user,
    signed_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (passed OR note IS NOT NULL),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CREATE INDEX ON learning.practice (company_id, enrolment_id);
CALL platform.protect_company_table('learning.practice');
CREATE TRIGGER practice_never_changes BEFORE UPDATE OR DELETE ON learning.practice FOR EACH ROW EXECUTE FUNCTION learning.never_changes();
