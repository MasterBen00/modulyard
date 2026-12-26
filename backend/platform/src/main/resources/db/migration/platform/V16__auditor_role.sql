-- A ready-made role that sees records and reports, and changes nothing. Companies that have a role of this name keep their own.
ALTER TABLE platform.role DROP CONSTRAINT role_ready_made_check;
ALTER TABLE platform.role ADD CONSTRAINT role_ready_made_check CHECK (ready_made IN ('MANAGER', 'STAFF', 'AUDITOR'));
WITH made AS (
    INSERT INTO platform.role (company_id, name, owner, ready_made)
    SELECT c.id, 'Auditor', false, 'AUDITOR' FROM platform.company c WHERE NOT EXISTS (SELECT 1 FROM platform.role r WHERE r.company_id = c.id AND lower(r.name) = 'auditor')
    RETURNING company_id, id)
INSERT INTO platform.role_permission
SELECT m.company_id, m.id, p.permission, 'ALL' FROM made m JOIN platform.role r ON r.company_id = m.company_id AND r.ready_made = 'MANAGER' JOIN platform.role_permission p ON p.role_id = r.id
 WHERE p.permission ~ '\.(view|see)$' AND split_part(p.permission, '.', 1) IN ('contacts', 'catalogue', 'accounting', 'inventory', 'purchasing', 'sales', 'assets', 'pos', 'subscriptions');
