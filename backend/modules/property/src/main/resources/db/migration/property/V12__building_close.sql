CREATE TABLE property.building_close (
    company_id uuid NOT NULL REFERENCES platform.company,
    building_id uuid NOT NULL,
    month date NOT NULL CHECK (extract(day FROM month) = 1),
    fee_percent numeric NOT NULL CHECK (fee_percent BETWEEN 0 AND 100),
    snapshot jsonb NOT NULL,
    prepared_by uuid NOT NULL REFERENCES platform.app_user,
    prepared_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES platform.app_user,
    approved_at timestamptz,
    PRIMARY KEY (company_id, building_id, month),
    FOREIGN KEY (company_id, building_id) REFERENCES property.building (company_id, id),
    CHECK ((approved_by IS NULL) = (approved_at IS NULL)),
    CHECK (approved_by IS DISTINCT FROM prepared_by)
);
CALL platform.protect_company_table('property.building_close');
CREATE INDEX ON property.unit (company_id, building_id);
