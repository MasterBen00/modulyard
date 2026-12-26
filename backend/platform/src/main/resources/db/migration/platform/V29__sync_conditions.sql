-- Which items of a list come in, and who wins when a value changed on both sides.
ALTER TABLE platform.connection_sync
    ADD COLUMN conditions jsonb   NOT NULL DEFAULT '[]',
    ADD COLUMN theirs_win boolean NOT NULL DEFAULT false;
ALTER TABLE platform.connection_sync_run ADD COLUMN left_out integer NOT NULL DEFAULT 0;
