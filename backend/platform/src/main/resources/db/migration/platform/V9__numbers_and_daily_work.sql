ALTER TABLE platform.branch ADD COLUMN code text CHECK (code ~ '^[A-Z0-9]{1,6}$');
CREATE UNIQUE INDEX branch_code ON platform.branch (company_id, code);

-- How a company wants its document numbers to look. No row means the usual INV-2026-0001.
CREATE TABLE platform.number_setting (
    company_id uuid    NOT NULL REFERENCES platform.company,
    kind       text    NOT NULL,
    prefix     text    NOT NULL CHECK (prefix ~ '^[A-Z0-9]{1,8}$'),
    digits     integer NOT NULL DEFAULT 4 CHECK (digits BETWEEN 1 AND 9),
    yearly     boolean NOT NULL DEFAULT true,
    by_branch  boolean NOT NULL DEFAULT false,
    PRIMARY KEY (company_id, kind),
    UNIQUE (company_id, prefix)
);
CALL platform.protect_company_table('platform.number_setting');

-- The worker finds companies whose morning has come, and remembers that their daily work is queued.
ALTER TABLE platform.company ADD COLUMN daily_on date;
CREATE POLICY worker_reads ON platform.company FOR SELECT USING (current_setting('modulyard.worker', true) = 'on');
CREATE POLICY worker_marks ON platform.company FOR UPDATE USING (current_setting('modulyard.worker', true) = 'on')
    WITH CHECK (current_setting('modulyard.worker', true) = 'on');
