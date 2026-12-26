-- What machines say themselves: running or stopped, and how many pieces their counter shows.
CREATE TABLE manufacturing.machine_signal (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    centre_id     uuid        NOT NULL,
    at            timestamptz NOT NULL,
    running       boolean,
    counter       numeric     CHECK (counter >= 0),
    -- Pieces since the signal before, and the step that was being worked on, when there was only one.
    made          numeric     NOT NULL DEFAULT 0 CHECK (made >= 0),
    work_order_id uuid,
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id),
    FOREIGN KEY (company_id, work_order_id) REFERENCES manufacturing.work_order (company_id, id)
);
CREATE INDEX ON manufacturing.machine_signal (company_id, centre_id, at DESC);
CREATE INDEX ON manufacturing.machine_signal (company_id, work_order_id) WHERE work_order_id IS NOT NULL;
CALL platform.protect_company_table('manufacturing.machine_signal');
