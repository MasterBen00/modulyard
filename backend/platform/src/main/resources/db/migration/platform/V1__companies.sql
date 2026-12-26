GRANT USAGE ON SCHEMA platform TO modulyard_app;
GRANT SELECT ON platform.flyway_schema_history TO modulyard_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA platform
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO modulyard_app;

CREATE TABLE platform.company (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    name          text        NOT NULL CHECK (btrim(name) <> ''),
    country_code  text        NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    currency_code text        NOT NULL CHECK (currency_code ~ '^[A-Z]{3}$'),
    sample        boolean     NOT NULL DEFAULT false,
    created_at    timestamptz NOT NULL DEFAULT now()
);

-- Loading the sample data twice must not create it twice.
CREATE UNIQUE INDEX company_sample_name ON platform.company (name) WHERE sample;
