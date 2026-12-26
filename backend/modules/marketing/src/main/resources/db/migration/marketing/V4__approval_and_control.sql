ALTER TABLE marketing.settings ADD COLUMN approval boolean NOT NULL DEFAULT false;
-- People who could get the campaign but do not, to see what it really brings.
ALTER TABLE marketing.campaign ADD COLUMN control_share integer CHECK (control_share BETWEEN 1 AND 50);
ALTER TABLE marketing.campaign ADD COLUMN approved_by_id uuid REFERENCES platform.app_user;
ALTER TABLE marketing.campaign ADD COLUMN approved_at timestamptz;
-- What was approved. It no longer fits after any change to the campaign or its email.
ALTER TABLE marketing.campaign ADD COLUMN approved_print text;
