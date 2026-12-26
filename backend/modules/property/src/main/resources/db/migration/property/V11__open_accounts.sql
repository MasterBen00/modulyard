-- The secret address at which residents see what their building cost.
ALTER TABLE property.property ADD COLUMN accounts_key text UNIQUE;
