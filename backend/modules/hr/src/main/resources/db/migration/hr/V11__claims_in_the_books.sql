-- Where an expense counts. Accounts belong to Accounting and projects to Projects, which an app may not have, so there is no key to them here.
ALTER TABLE hr.claim_kind ADD COLUMN account_id uuid;
ALTER TABLE hr.claim_line ADD COLUMN project_id uuid;
