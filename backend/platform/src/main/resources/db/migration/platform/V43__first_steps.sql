-- The guide with first steps on the home page. Companies that work already do not need it.
ALTER TABLE platform.company ADD COLUMN first_steps_hidden boolean NOT NULL DEFAULT true;
ALTER TABLE platform.company ALTER COLUMN first_steps_hidden SET DEFAULT false;
