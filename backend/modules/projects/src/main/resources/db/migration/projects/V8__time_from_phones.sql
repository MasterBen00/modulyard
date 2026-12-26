ALTER TABLE projects.time_entry ADD COLUMN phone_key uuid;
-- A phone that got no answer sends its hours again.
CREATE UNIQUE INDEX hours_from_a_phone_count_once ON projects.time_entry (company_id, user_id, phone_key) WHERE phone_key IS NOT NULL;
