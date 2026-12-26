-- A file from other software: which one, what is the same for every row, and whether all rows make one record.
ALTER TABLE platform.import_run
    ADD COLUMN source   text,
    ADD COLUMN fixed    jsonb   NOT NULL DEFAULT '{}',
    ADD COLUMN together boolean NOT NULL DEFAULT false;
