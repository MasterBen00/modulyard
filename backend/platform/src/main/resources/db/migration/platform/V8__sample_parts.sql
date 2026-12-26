-- Which modules already added their samples, so a module added later still gets its turn.
ALTER TABLE platform.company ADD COLUMN sample_parts text[] NOT NULL DEFAULT '{}';
