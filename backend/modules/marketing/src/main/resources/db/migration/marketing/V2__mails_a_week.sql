-- The most campaign mails one person gets in seven days, or null for no limit.
ALTER TABLE marketing.settings ADD COLUMN per_person integer CHECK (per_person BETWEEN 1 AND 50);
CREATE INDEX ON marketing.message (company_id, email, claimed_at);
