-- Resolve the copy exclusions once before inspecting the columns and foreign keys of each table.
CREATE OR REPLACE FUNCTION platform.copy_company(target uuid, title text, person uuid) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    source uuid := platform.current_company();
    people uuid[];
    waiting oid[];
    everything oid[];
    excluded oid[];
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

    SELECT array_agg(tab ORDER BY tab) FILTER (WHERE copied),
           coalesce(array_agg(tab) FILTER (WHERE NOT copied), '{}'::oid[])
      INTO everything, excluded FROM platform.company_tables();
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
                   EXISTS (SELECT 1 FROM pg_constraint k WHERE k.confrelid = ANY (excluded) AND k.contype = 'f' AND k.conrelid = next AND a.attnum = ANY (k.conkey)) AS gone,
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
        SELECT coalesce(string_agg(format(' AND %I IS NULL', a.attname), ''), '') INTO kept FROM pg_constraint k
          JOIN pg_attribute a ON a.attrelid = next AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' WHERE k.confrelid = ANY (excluded) AND k.contype = 'f' AND k.conrelid = next AND k.confdeltype = 'c';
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
