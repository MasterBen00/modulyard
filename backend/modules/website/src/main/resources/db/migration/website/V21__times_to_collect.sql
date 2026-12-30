-- Customers choose when they collect an order, and only so many come at the same time.
ALTER TABLE website.delivery_way
    ADD COLUMN times        boolean NOT NULL DEFAULT false,
    ADD COLUMN opens        text CHECK (opens ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    ADD COLUMN closes       text CHECK (closes ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    ADD COLUMN step_minutes integer CHECK (step_minutes BETWEEN 5 AND 480),
    ADD COLUMN most         integer CHECK (most >= 1),
    ADD COLUMN lead_minutes integer CHECK (lead_minutes BETWEEN 0 AND 10080),
    ADD COLUMN days_ahead   integer CHECK (days_ahead BETWEEN 0 AND 30),
    ADD COLUMN closed_on    text[],
    ADD CHECK (NOT times OR kind = 'COLLECT' AND opens < closes AND step_minutes IS NOT NULL AND lead_minutes IS NOT NULL AND days_ahead IS NOT NULL);
ALTER TABLE website.cart ADD COLUMN collect_at timestamptz;
ALTER TABLE website.store_order ADD COLUMN collect_at timestamptz, ADD COLUMN way_id uuid, ADD FOREIGN KEY (company_id, way_id) REFERENCES website.delivery_way (company_id, id);
CREATE INDEX ON website.store_order (company_id, way_id, collect_at) WHERE collect_at IS NOT NULL;
