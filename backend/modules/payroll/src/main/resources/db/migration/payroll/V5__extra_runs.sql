-- A run between two periods: a bonus, something that was forgotten, or money that cannot wait.
ALTER TABLE payroll.run DROP CONSTRAINT run_pays_check, ADD CONSTRAINT run_pays_check CHECK (pays IN ('MONTH', 'WEEK', 'EXTRA')),
    ADD COLUMN reason text, ADD COLUMN corrections boolean NOT NULL DEFAULT false, ADD COLUMN claims boolean NOT NULL DEFAULT false,
    ADD CHECK (pays <> 'EXTRA' OR btrim(reason) <> '');
-- How many festival bonuses a person gets in a calendar year. Empty means that nobody counts them.
ALTER TABLE payroll.setting ADD COLUMN festival_most integer CHECK (festival_most BETWEEN 1 AND 12);
