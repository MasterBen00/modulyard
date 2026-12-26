-- People from outside. What a company adds for its staff is never given to them by itself.
ALTER TABLE platform.role ADD COLUMN guest boolean NOT NULL DEFAULT false;
UPDATE platform.role SET guest = true WHERE name = 'Chat guest' AND NOT owner AND ready_made IS NULL;
-- Kinds of records that companies made were given to every role.
DELETE FROM platform.role_permission p USING platform.role r WHERE r.id = p.role_id AND p.permission LIKE 'own.%' AND (r.guest OR r.ready_made = 'AUDITOR' AND p.permission NOT LIKE '%.view');
