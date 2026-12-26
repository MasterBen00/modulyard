-- What a customer wants to spend on usage in one period at most. They hear at 80% and when it is reached.
ALTER TABLE subscriptions.subscription ADD COLUMN usage_cap numeric CHECK (usage_cap > 0);
ALTER TABLE subscriptions.subscription ADD COLUMN cap_period date;
ALTER TABLE subscriptions.subscription ADD COLUMN cap_told integer NOT NULL DEFAULT 0 CHECK (cap_told IN (0, 80, 100));
