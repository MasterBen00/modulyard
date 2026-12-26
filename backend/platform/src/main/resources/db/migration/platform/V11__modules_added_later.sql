-- The roles every company starts with, also after they get another name. A module that is added to the app later gives them its usual rights, once.
ALTER TABLE platform.role ADD COLUMN ready_made text CHECK (ready_made IN ('MANAGER', 'STAFF'));
UPDATE platform.role SET ready_made = upper(name) WHERE name IN ('Manager', 'Staff');
ALTER TABLE platform.company ADD COLUMN known_modules text[] NOT NULL DEFAULT '{}';
UPDATE platform.company c SET known_modules = ARRAY(SELECT DISTINCT split_part(permission, '.', 1) FROM platform.role_permission p WHERE p.company_id = c.id) || '{platform}'::text[];
