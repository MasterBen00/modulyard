-- What-if mode: a separate copy of a company to try things in. Only the owner who made it can open it.
ALTER TABLE platform.company
    ADD COLUMN trial_of uuid REFERENCES platform.company,
    ADD COLUMN trial_by uuid REFERENCES platform.app_user,
    ADD COLUMN trial_at timestamptz,
    ADD CONSTRAINT trial_is_complete CHECK ((trial_of IS NULL) = (trial_by IS NULL) AND (trial_of IS NULL) = (trial_at IS NULL) AND trial_of IS DISTINCT FROM id);
CREATE INDEX ON platform.company (trial_of) WHERE trial_of IS NOT NULL;

/* The id that something gets in the copy. The first half holds the time, so everything keeps its order. */
CREATE FUNCTION platform.twin(old uuid, target uuid) RETURNS uuid LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT (left(replace(old::text, '-', ''), 16) || '8' || right(md5(old::text || target::text), 15))::uuid
$$;

/* Ids inside texts, such as in a link or in the settings of a dashboard. People stay who they are. */
CREATE FUNCTION platform.twin_text(old text, target uuid, people uuid[]) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE found text;
BEGIN
    FOR found IN SELECT DISTINCT m[1] FROM regexp_matches(old, '([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})', 'g') m LOOP
        IF found::uuid <> ALL (people) THEN old := replace(old, found, platform.twin(found::uuid, target)::text); END IF;
    END LOOP;
    RETURN old;
END $$;

/* The tables with rows of one company, and whether they go into a copy. Left out: secrets and what works towards the outside. */
CREATE FUNCTION platform.company_tables() RETURNS TABLE (tab oid, copied boolean) LANGUAGE sql STABLE AS $$
    WITH RECURSIVE t AS (
        SELECT c.oid, a.attnum FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'company_id'
         WHERE c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema')
    ), out AS (
        SELECT t.oid FROM t WHERE t.oid::regclass::text IN ('platform.job', 'platform.notification', 'platform.automation_run', 'platform.connection')
            OR EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = t.oid AND a.attname IN ('token_hash', 'state_hash', 'sealed') AND NOT a.attisdropped)
        UNION
        -- What cannot exist without something that is left out is left out too.
        SELECT k.conrelid FROM out JOIN pg_constraint k ON k.contype = 'f' AND k.confrelid = out.oid AND k.conrelid <> out.oid
         WHERE k.conrelid IN (SELECT oid FROM t) AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' AND NOT a.attnotnull)
    )
    SELECT t.oid, t.oid NOT IN (SELECT oid FROM out) FROM t
$$;

/* Switches the rules of the tables off or on for one moment of work: a copy holds rows that were right already. The lock keeps others from writing meanwhile. */
CREATE FUNCTION platform.rules(tables oid[], moment int, active boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE r record;
BEGIN
    FOR r IN SELECT g.tgrelid::regclass AS tab, g.tgname FROM pg_trigger g WHERE g.tgrelid = ANY (tables) AND NOT g.tgisinternal AND g.tgtype & moment <> 0 ORDER BY g.tgrelid, g.tgname LOOP
        EXECUTE format('ALTER TABLE %s %s TRIGGER %I', r.tab, CASE WHEN active THEN 'ENABLE' ELSE 'DISABLE' END, r.tgname);
    END LOOP;
END $$;

CREATE FUNCTION platform.copy_company(target uuid, title text, person uuid) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    source uuid := platform.current_company();
    people uuid[];
    waiting oid[];
    everything oid[];
    finished oid[] := '{}';
    next oid;
    late boolean;
    kept text;
    cols text;
    vals text;
    sets text;
    later text[] := '{}';
    c record;
BEGIN
    IF source IS NULL OR target = source THEN RAISE EXCEPTION 'No company to copy'; END IF;
    IF NOT EXISTS (SELECT 1 FROM platform.membership m JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id AND r.owner
                    WHERE m.company_id = source AND m.user_id = person AND m.active) THEN RAISE EXCEPTION 'Only an owner can copy a company'; END IF;
    IF EXISTS (SELECT 1 FROM platform.company WHERE id = source AND trial_of IS NOT NULL) THEN RAISE EXCEPTION 'A copy cannot be copied'; END IF;
    PERFORM set_config('lock_timeout', '10s', true);
    SELECT array_agg(id) INTO people FROM platform.app_user;

    SELECT string_agg(quote_ident(attname), ', '), string_agg(CASE attname WHEN 'id' THEN '$1' WHEN 'name' THEN '$2' WHEN 'sample' THEN 'false' WHEN 'trial_of' THEN 'id' WHEN 'trial_by' THEN '$3' WHEN 'trial_at' THEN 'now()' ELSE quote_ident(attname) END, ', ')
      INTO cols, vals FROM pg_attribute WHERE attrelid = 'platform.company'::regclass AND attnum > 0 AND NOT attisdropped;
    EXECUTE format('INSERT INTO platform.company (%s) SELECT %s FROM platform.company WHERE id = $4', cols, vals) USING target, title, person, source;

    SELECT array_agg(tab ORDER BY tab) FILTER (WHERE copied) INTO everything FROM platform.company_tables();
    waiting := everything;
    PERFORM platform.rules(everything, 4, false);
    WHILE cardinality(waiting) > 0 LOOP
        -- First what refers to nothing that is still to come. In a circle, a table where the reference may be filled in later.
        SELECT w INTO next FROM unnest(waiting) w
         WHERE NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.contype = 'f' AND k.conrelid = w AND k.confrelid <> w AND k.confrelid = ANY (waiting)) ORDER BY w LIMIT 1;
        late := next IS NULL;
        IF late THEN
            SELECT w INTO next FROM unnest(waiting) w
             WHERE NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.contype = 'f' AND k.conrelid = w AND k.confrelid <> w AND k.confrelid = ANY (waiting)
                                  AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = w AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' AND NOT a.attnotnull)) ORDER BY w LIMIT 1;
            IF next IS NULL THEN RAISE EXCEPTION 'These tables cannot be put in order: %', waiting::regclass[]; END IF;
        END IF;
        cols := NULL; vals := NULL; sets := NULL;
        FOR c IN
            SELECT a.attname, a.attnotnull, a.atttypid::regtype::text AS kind, a.attnum,
                   EXISTS (SELECT 1 FROM pg_constraint k WHERE k.contype = 'f' AND k.conrelid = next AND k.confrelid = 'platform.app_user'::regclass AND a.attnum = ANY (k.conkey)) AS person,
                   EXISTS (SELECT 1 FROM pg_constraint k WHERE k.contype = 'f' AND k.conrelid = next AND k.confrelid <> next AND a.attnum = ANY (k.conkey) AND k.confrelid = ANY (waiting)) AS early,
                   EXISTS (SELECT 1 FROM pg_constraint k JOIN platform.company_tables() x ON x.tab = k.confrelid AND NOT x.copied WHERE k.contype = 'f' AND k.conrelid = next AND a.attnum = ANY (k.conkey)) AS gone,
                   -- A code that the whole app can have only once, such as the address of a website.
                   EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = next AND i.indisunique AND i.indnkeyatts = 1 AND i.indkey[0] = a.attnum) AS once
              FROM pg_attribute a WHERE a.attrelid = next AND a.attnum > 0 AND NOT a.attisdropped AND a.attgenerated = '' ORDER BY a.attnum
        LOOP
            cols := concat_ws(', ', cols, quote_ident(c.attname));
            vals := concat_ws(', ', vals, CASE
                WHEN c.attname = 'company_id' THEN '$1'
                WHEN c.person THEN quote_ident(c.attname)
                WHEN c.gone OR (c.early AND NOT c.attnotnull) THEN 'NULL'
                WHEN c.kind = 'uuid' AND c.attname = 'id' THEN 'platform.twin(id, $1)'
                WHEN c.kind = 'uuid' THEN format('CASE WHEN %1$I = ANY ($2) THEN %1$I ELSE platform.twin(%1$I, $1) END', c.attname)
                WHEN c.kind = 'uuid[]' THEN format('(SELECT array_agg(CASE WHEN u = ANY ($2) THEN u ELSE platform.twin(u, $1) END ORDER BY n) FROM unnest(%1$I) WITH ORDINALITY x(u, n)) || CASE WHEN %1$I IS NOT NULL THEN ''{}''::uuid[] END', c.attname)
                WHEN c.kind = 'text' AND c.once THEN format('left(md5(%I || $1::text), greatest(12, least(32, length(%1$I))))', c.attname)
                WHEN c.kind IN ('text', 'jsonb', 'text[]') THEN format('CASE WHEN %1$I::text ~ ''[0-9a-f]{8}-[0-9a-f]{4}-'' THEN platform.twin_text(%1$I::text, $1, $2)::%2$s ELSE %1$I END', c.attname, c.kind)
                WHEN next = 'platform.automation'::regclass AND c.attname = 'secret' THEN 'NULL'
                ELSE quote_ident(c.attname) END);
            IF c.early AND NOT c.attnotnull THEN sets := concat_ws(', ', sets, format('%1$I = platform.twin(o.%1$I, $1)', c.attname)); END IF;
        END LOOP;
        -- A row that goes away together with something that is left out, such as a time held for a visitor, is left out as well.
        SELECT coalesce(string_agg(format(' AND %I IS NULL', a.attname), ''), '') INTO kept FROM pg_constraint k JOIN platform.company_tables() x ON x.tab = k.confrelid AND NOT x.copied
          JOIN pg_attribute a ON a.attrelid = next AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' WHERE k.contype = 'f' AND k.conrelid = next AND k.confdeltype = 'c';
        EXECUTE format('INSERT INTO %1$s (%2$s) SELECT %3$s FROM %1$s WHERE company_id = $3%4$s', next::regclass, cols, vals, kept) USING target, people, source;
        IF sets IS NOT NULL THEN later := later || format('UPDATE %1$s t SET %2$s FROM %1$s o WHERE o.company_id = $2 AND t.company_id = $1 AND t.id = platform.twin(o.id, $1)', next::regclass, sets); END IF;
        waiting := array_remove(waiting, next);
    END LOOP;
    -- Checks that wait for the end have to be done before a table can be changed.
    SET CONSTRAINTS ALL IMMEDIATE;
    PERFORM platform.rules(everything, 16, false);
    FOREACH sets IN ARRAY later LOOP EXECUTE sets USING target, source; END LOOP;
    PERFORM platform.rules(everything, 4 | 16, true);
END $$;

/* Removes a copy completely. A real company can never be removed this way. */
CREATE FUNCTION platform.remove_trial(target uuid, person uuid) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    everything oid[];
    waiting oid[];
    next oid;
    c record;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM platform.company WHERE id = target AND trial_of = platform.current_company() AND trial_by = person) THEN RAISE EXCEPTION 'This is not your copy'; END IF;
    PERFORM set_config('lock_timeout', '10s', true);
    SELECT array_agg(tab ORDER BY tab) INTO everything FROM platform.company_tables();
    waiting := everything;
    -- Whoever has the copy open is back in the real company.
    UPDATE platform.user_session SET company_id = platform.current_company() WHERE company_id = target;
    PERFORM platform.rules(everything, 8 | 16, false);
    FOR c IN SELECT k.conrelid::regclass AS tab, a.attname FROM pg_constraint k JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' AND NOT a.attnotnull
              WHERE k.contype = 'f' AND k.conrelid = ANY (everything) AND k.confrelid = ANY (everything) AND k.confrelid <> k.conrelid
                AND EXISTS (SELECT 1 FROM pg_constraint b WHERE b.contype = 'f' AND b.conrelid = k.confrelid AND b.confrelid = k.conrelid) LOOP
        EXECUTE format('UPDATE %s SET %I = NULL WHERE company_id = $1', c.tab, c.attname) USING target;
    END LOOP;
    WHILE cardinality(waiting) > 0 LOOP
        SELECT w INTO next FROM unnest(waiting) w
         WHERE NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.contype = 'f' AND k.confrelid = w AND k.conrelid <> w AND k.conrelid = ANY (waiting)
                              AND NOT EXISTS (SELECT 1 FROM pg_constraint b WHERE b.contype = 'f' AND b.conrelid = w AND b.confrelid = k.conrelid)) ORDER BY w LIMIT 1;
        IF next IS NULL THEN RAISE EXCEPTION 'These tables cannot be put in order: %', waiting::regclass[]; END IF;
        EXECUTE format('DELETE FROM %s WHERE company_id = $1', next::regclass) USING target;
        waiting := array_remove(waiting, next);
    END LOOP;
    DELETE FROM platform.company WHERE id = target;
    SET CONSTRAINTS ALL IMMEDIATE;
    PERFORM platform.rules(everything, 8 | 16, true);
END $$;

REVOKE ALL ON FUNCTION platform.copy_company(uuid, text, uuid), platform.remove_trial(uuid, uuid), platform.rules(oid[], int, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform.copy_company(uuid, text, uuid), platform.remove_trial(uuid, uuid) TO modulyard_app;
