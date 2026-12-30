-- Tickets of people who write from their phone. The answer goes back to the same number.
ALTER TABLE helpdesk.ticket ADD COLUMN requester_phone text;
ALTER TABLE helpdesk.ticket DROP CONSTRAINT ticket_source_check;
ALTER TABLE helpdesk.ticket ADD CONSTRAINT ticket_source_check CHECK (source IN ('EMAIL', 'FORM', 'PORTAL', 'API', 'MANUAL', 'STAFF', 'CHAT', 'WHATSAPP'));
ALTER TABLE helpdesk.ticket ADD CONSTRAINT whatsapp_has_a_number CHECK (source <> 'WHATSAPP' OR requester_phone IS NOT NULL OR requester_name IS NULL);
CREATE INDEX ON helpdesk.ticket (company_id, requester_phone, id DESC) WHERE requester_phone IS NOT NULL;
