-- Why it broke, to see what breaks most.
ALTER TABLE assets.work_order ADD COLUMN cause text CHECK (cause IN ('WEAR', 'MISUSE', 'NO_CARE', 'PART', 'POWER', 'ACCIDENT', 'OTHER'));
