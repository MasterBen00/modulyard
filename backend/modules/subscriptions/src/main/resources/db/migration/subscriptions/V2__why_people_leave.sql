ALTER TABLE subscriptions.subscription ADD COLUMN left_because text CHECK (left_because IN ('PRICE', 'UNUSED', 'MISSING', 'OTHER_FIRM', 'SERVICE', 'CLOSED', 'OTHER'));
