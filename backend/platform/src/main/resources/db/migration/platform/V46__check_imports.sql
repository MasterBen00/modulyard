ALTER TABLE platform.import_run
    DROP CONSTRAINT import_run_status_check,
    ADD CHECK (status IN ('uploaded', 'checking', 'checked', 'running', 'done', 'undone')),
    ADD COLUMN check_worker uuid;
