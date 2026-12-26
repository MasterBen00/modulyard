-- A report can also be put on the file server of the company, with the rights of the person who asked for it.
ALTER TABLE reports.schedule ADD COLUMN place text NOT NULL DEFAULT 'EMAIL' CHECK (place IN ('EMAIL', 'SERVER'));
