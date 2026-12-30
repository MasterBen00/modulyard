ALTER TABLE catalogue.item ADD COLUMN launch_on date,
    ADD COLUMN launch_requested_by_id uuid REFERENCES platform.app_user,
    ADD COLUMN launch_approved_by_id uuid REFERENCES platform.app_user,
    ADD COLUMN launched_at timestamptz,
    ADD CHECK ((launch_on IS NULL) = (launch_requested_by_id IS NULL)),
    ADD CHECK (launch_approved_by_id IS NULL OR launch_requested_by_id IS DISTINCT FROM launch_approved_by_id),
    ADD CHECK (launch_approved_by_id IS NULL OR launch_on IS NOT NULL),
    ADD CHECK (launched_at IS NULL OR launch_approved_by_id IS NOT NULL);
CREATE INDEX ON catalogue.item (company_id, launch_on) WHERE launch_approved_by_id IS NOT NULL AND launched_at IS NULL AND archived_at IS NULL;
