-- A company on hold could go on working in a copy that it made to try something. Its copies now follow it, with the same plan.
CREATE OR REPLACE FUNCTION platform.operator_set(target uuid, new_plan uuid, held boolean, why text) RETURNS boolean LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH changed AS (UPDATE platform.company SET plan_id = new_plan, held_at = CASE WHEN held THEN coalesce(held_at, now()) END, held_text = CASE WHEN held THEN why END
                      WHERE id = target AND trial_of IS NULL OR trial_of = target RETURNING 1)
    SELECT EXISTS (SELECT 1 FROM changed)
$$;

UPDATE platform.company c SET held_at = o.held_at, held_text = o.held_text, plan_id = o.plan_id FROM platform.company o WHERE o.id = c.trial_of;
