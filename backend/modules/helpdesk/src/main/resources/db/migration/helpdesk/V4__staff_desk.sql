-- Colleagues ask here too, for example the people who look after computers or the office.
ALTER TABLE helpdesk.queue ADD COLUMN for_staff boolean NOT NULL DEFAULT false;
ALTER TABLE helpdesk.ticket ADD COLUMN staff_id uuid REFERENCES platform.app_user;
CREATE INDEX ON helpdesk.ticket (company_id, staff_id) WHERE staff_id IS NOT NULL;
ALTER TABLE helpdesk.ticket DROP CONSTRAINT ticket_source_check;
ALTER TABLE helpdesk.ticket ADD CONSTRAINT ticket_source_check CHECK (source IN ('EMAIL', 'FORM', 'PORTAL', 'API', 'MANUAL', 'STAFF'));
-- STAFF is read by members of the company only.
ALTER TABLE helpdesk.article DROP CONSTRAINT article_state_check;
ALTER TABLE helpdesk.article ADD CONSTRAINT article_state_check CHECK (state IN ('DRAFT', 'PUBLIC', 'STAFF'));
