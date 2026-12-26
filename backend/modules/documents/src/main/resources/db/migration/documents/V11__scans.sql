-- Whether text recognition looked at this file, so nothing is read twice.
ALTER TABLE documents.version ADD COLUMN scanned boolean NOT NULL DEFAULT false;
GRANT UPDATE (scanned) ON documents.version TO modulyard_app;
