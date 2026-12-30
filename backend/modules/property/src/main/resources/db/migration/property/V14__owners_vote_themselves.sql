-- Owners vote in the customer portal. Then nobody of the staff enters the vote.
ALTER TABLE property.meeting_vote ALTER COLUMN entered_by DROP NOT NULL;
