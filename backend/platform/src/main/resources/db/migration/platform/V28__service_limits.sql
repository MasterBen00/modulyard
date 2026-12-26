-- A second service for when the first one fails, and how much each may be used in a month.
ALTER TABLE platform.connection
    ADD COLUMN backup       boolean NOT NULL DEFAULT false,
    ADD COLUMN price        numeric CHECK (price >= 0),
    ADD COLUMN warn_at      integer CHECK (warn_at > 0),
    ADD COLUMN most         integer CHECK (most > 0),
    ADD COLUMN warned_month date;
DROP INDEX platform.connection_one_active;
CREATE UNIQUE INDEX connection_one_active ON platform.connection (company_id, kind, backup) WHERE active;
CREATE INDEX ON platform.connection_call (connection_id, finished_at) WHERE status = 'done';
