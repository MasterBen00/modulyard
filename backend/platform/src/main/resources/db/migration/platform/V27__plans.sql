-- For whoever offers the app to many companies: what each of them may use. Without a plan nothing is limited.
CREATE TABLE platform.plan (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    name        text NOT NULL UNIQUE CHECK (length(name) BETWEEN 1 AND 80),
    about       text NOT NULL DEFAULT '',
    people      integer CHECK (people > 0),
    storage_mb  integer CHECK (storage_mb > 0),
    modules_off text[] NOT NULL DEFAULT '{}',
    for_new     boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX one_plan_for_new ON platform.plan (for_new) WHERE for_new;

ALTER TABLE platform.company
    ADD COLUMN plan_id uuid REFERENCES platform.plan,
    ADD COLUMN held_at timestamptz,
    ADD COLUMN held_text text;

CREATE FUNCTION platform.first_plan() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.plan_id IS NULL AND NEW.trial_of IS NULL THEN SELECT id INTO NEW.plan_id FROM platform.plan WHERE for_new; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER first_plan BEFORE INSERT ON platform.company FOR EACH ROW EXECUTE FUNCTION platform.first_plan();

-- An operator sees how much a company uses, never what is in it. The app checks who asks.
CREATE FUNCTION platform.operator_companies() RETURNS TABLE (id uuid, name text, country_code text, created_at timestamptz, owner_email text, plan_id uuid, held_at timestamptz, held_text text,
        people integer, bytes bigint, last_change timestamptz) LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT c.id, c.name::text, c.country_code::text, c.created_at,
           (SELECT u.email::text FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id
             WHERE m.company_id = c.id AND m.active AND r.owner ORDER BY m.id LIMIT 1),
           c.plan_id, c.held_at, c.held_text,
           (SELECT count(*)::integer FROM platform.membership m WHERE m.company_id = c.id AND m.active),
           (SELECT coalesce(sum(f.size), 0)::bigint FROM platform.stored_file f WHERE f.company_id = c.id),
           (SELECT max(h.created_at) FROM platform.record_history h WHERE h.company_id = c.id)
      FROM platform.company c WHERE c.trial_of IS NULL ORDER BY c.name, c.id
$$;
CREATE FUNCTION platform.operator_set(target uuid, new_plan uuid, held boolean, why text) RETURNS boolean LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH changed AS (UPDATE platform.company SET plan_id = new_plan, held_at = CASE WHEN held THEN coalesce(held_at, now()) END, held_text = CASE WHEN held THEN why END
                      WHERE id = target AND trial_of IS NULL RETURNING 1)
    SELECT EXISTS (SELECT 1 FROM changed)
$$;
REVOKE ALL ON FUNCTION platform.operator_companies(), platform.operator_set(uuid, uuid, boolean, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform.operator_companies(), platform.operator_set(uuid, uuid, boolean, text) TO modulyard_app;
