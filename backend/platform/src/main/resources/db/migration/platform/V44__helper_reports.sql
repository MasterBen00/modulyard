-- The helper can also suggest a report. It is no record, so it has no version to compare.
ALTER TABLE platform.helper_suggestion DROP CONSTRAINT helper_suggestion_kind_check, DROP CONSTRAINT helper_suggestion_check;
ALTER TABLE platform.helper_suggestion ADD CONSTRAINT helper_suggestion_kind_check CHECK (kind IN ('CREATE', 'CHANGE', 'ACTION', 'REPORT')),
    ADD CONSTRAINT helper_suggestion_check CHECK (CASE WHEN kind IN ('CREATE', 'REPORT') THEN version IS NULL ELSE record_id IS NOT NULL AND version IS NOT NULL END);
