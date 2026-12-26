-- A head office or a parent can pay for the subscription of somebody else.
ALTER TABLE subscriptions.subscription ADD COLUMN payer_id uuid;
ALTER TABLE subscriptions.subscription ADD FOREIGN KEY (company_id, payer_id) REFERENCES contacts.contact (company_id, id);
CREATE INDEX ON subscriptions.subscription (company_id, payer_id) WHERE payer_id IS NOT NULL;
