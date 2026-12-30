ALTER TABLE platform.record_task ADD COLUMN followup_key text;
CREATE UNIQUE INDEX record_task_open_followup ON platform.record_task (company_id, record_type, record_id, followup_key)
    WHERE done_at IS NULL AND followup_key IS NOT NULL;
