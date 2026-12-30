ALTER TABLE platform.connection_sync_run ADD COLUMN reconciled boolean NOT NULL DEFAULT false,
    ADD COLUMN replay_count integer CHECK (replay_count > 0),
    ADD UNIQUE (company_id, id);
ALTER TABLE platform.connection_sync_run ALTER COLUMN reconciled SET DEFAULT true;

CREATE TABLE platform.sync_outcome (
    company_id uuid NOT NULL REFERENCES platform.company,
    run_id uuid NOT NULL,
    outside_id text NOT NULL,
    outcome text NOT NULL CHECK (outcome IN ('added', 'changed', 'same', 'failed', 'left_out')),
    record_id uuid,
    kept text[] NOT NULL DEFAULT '{}',
    error text,
    PRIMARY KEY (company_id, run_id, outside_id),
    FOREIGN KEY (company_id, run_id) REFERENCES platform.connection_sync_run (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('platform.sync_outcome');
