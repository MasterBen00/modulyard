-- Each module keeps its tables in a schema of its own and calls this first.
CREATE PROCEDURE platform.open_module_schema(name text) LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('GRANT USAGE ON SCHEMA %I TO modulyard_app', name);
    EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO modulyard_app', name);
END $$;

ALTER TABLE platform.company ALTER COLUMN brand_color SET DEFAULT '#0b6cff';
UPDATE platform.company SET brand_color = '#0b6cff' WHERE brand_color = '#2059eb';
