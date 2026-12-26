-- Goods that must stay cold (or warm), and what the thermometer in the vehicle said.
ALTER TABLE delivery.job ADD COLUMN keep_from numeric CHECK (keep_from BETWEEN -200 AND 200), ADD COLUMN keep_to numeric CHECK (keep_to BETWEEN -200 AND 200), ADD COLUMN handling text[] NOT NULL DEFAULT '{}', ADD CHECK (keep_to >= keep_from);
CREATE TABLE delivery.temperature (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    route_id   uuid        NOT NULL,
    at         timestamptz NOT NULL,
    celsius    numeric     NOT NULL CHECK (celsius BETWEEN -200 AND 200),
    user_id    uuid REFERENCES platform.app_user,
    UNIQUE (company_id, route_id, at),
    FOREIGN KEY (company_id, route_id) REFERENCES delivery.route (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('delivery.temperature');
