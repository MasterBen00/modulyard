-- Two tables that point at each other: the one that must point is deleted first.
CREATE OR REPLACE FUNCTION platform.remove_trial(target uuid, person uuid) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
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
                              AND NOT (EXISTS (SELECT 1 FROM pg_constraint b WHERE b.contype = 'f' AND b.conrelid = w AND b.confrelid = k.conrelid)
                                  -- Only a reference that was emptied above may be passed over.
                                  AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' AND NOT a.attnotnull))) ORDER BY w LIMIT 1;
        IF next IS NULL THEN RAISE EXCEPTION 'These tables cannot be put in order: %', waiting::regclass[]; END IF;
        EXECUTE format('DELETE FROM %s WHERE company_id = $1', next::regclass) USING target;
        waiting := array_remove(waiting, next);
    END LOOP;
    DELETE FROM platform.company WHERE id = target;
    SET CONSTRAINTS ALL IMMEDIATE;
    PERFORM platform.rules(everything, 8 | 16, true);
END $$;
