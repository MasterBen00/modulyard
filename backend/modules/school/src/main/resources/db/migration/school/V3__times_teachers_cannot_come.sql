-- When a teacher never has lessons, such as every Friday or the first lesson on Mondays.
CREATE TABLE school.not_free (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL CHECK (btrim(name) <> ''), member_id uuid NOT NULL, day text NOT NULL CHECK (day IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')), period_id uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, period_id) REFERENCES school.period (company_id, id)
);
CALL platform.make_record_table('school.not_free');
CALL platform.protect_company_table('school.not_free');
CREATE INDEX ON school.not_free (company_id, member_id);
