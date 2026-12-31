-- A hook belongs to the key that made it, and goes with it.
ALTER TABLE platform.automation ADD COLUMN api_key_id uuid REFERENCES platform.api_key (id) ON DELETE CASCADE;
CREATE INDEX automation_api_key ON platform.automation (api_key_id) WHERE api_key_id IS NOT NULL;

-- Older hooks did not note their key. With one key of that person it is clear. Without any key left the hook stops.
-- With several keys it stays as it is: the owner sees it under Automation.
UPDATE platform.automation a SET api_key_id = (SELECT k.id FROM platform.api_key k WHERE k.company_id = a.company_id AND k.user_id = a.works_as)
 WHERE a.settings ->> 'label' = 'hook' AND (SELECT count(*) FROM platform.api_key k WHERE k.company_id = a.company_id AND k.user_id = a.works_as) = 1;
UPDATE platform.automation a SET active = false
 WHERE a.settings ->> 'label' = 'hook' AND NOT EXISTS (SELECT 1 FROM platform.api_key k WHERE k.company_id = a.company_id AND k.user_id = a.works_as);
