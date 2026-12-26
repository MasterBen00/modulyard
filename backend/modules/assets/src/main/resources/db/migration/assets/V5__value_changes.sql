-- What changes the value of an asset after it is in the books.
ALTER TABLE assets.asset
    ADD COLUMN building   boolean NOT NULL DEFAULT false,
    -- What it was worth when its plan last started anew. Empty while the first plan runs.
    ADD COLUMN plan_value numeric CHECK (plan_value >= 0);
ALTER TABLE assets.value_change
    ADD COLUMN surplus numeric NOT NULL DEFAULT 0, -- change of the revaluation surplus in equity
    ADD COLUMN loss    numeric NOT NULL DEFAULT 0, -- change of the losses that went through profit
    ADD COLUMN before  jsonb;                      -- the asset as it was, to take the change back
ALTER TABLE assets.value_change DROP CONSTRAINT value_change_kind_check;
ALTER TABLE assets.value_change ADD CONSTRAINT value_change_kind_check CHECK (kind IN ('PURCHASE', 'OPENING', 'DEPRECIATION', 'DISPOSAL', 'IMPROVEMENT', 'LOSS', 'REVALUED', 'READY'));
