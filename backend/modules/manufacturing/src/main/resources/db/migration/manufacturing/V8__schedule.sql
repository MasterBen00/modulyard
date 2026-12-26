-- A schedule that never gives a work centre more work than it has hours. ISO days: 1 is Monday.
ALTER TABLE manufacturing.settings ADD COLUMN days_off smallint[] NOT NULL DEFAULT '{6,7}' CHECK (days_off <@ '{1,2,3,4,5,6,7}'::smallint[] AND cardinality(days_off) < 7);
ALTER TABLE manufacturing.material_step ADD COLUMN days integer CHECK (days BETWEEN 0 AND 365);
ALTER TABLE manufacturing.work_order ADD COLUMN days integer CHECK (days BETWEEN 0 AND 365);
-- The place in the line that somebody gave it. Without one, urgent orders and early days come first.
ALTER TABLE manufacturing.production_order ADD COLUMN turn integer;

CREATE TABLE manufacturing.plan_copy (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 100),
    content    jsonb       NOT NULL,
    made_by    uuid        REFERENCES platform.app_user ON DELETE SET NULL,
    made_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, name)
);
CALL platform.protect_company_table('manufacturing.plan_copy');
