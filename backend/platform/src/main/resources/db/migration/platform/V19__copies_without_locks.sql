/* Making or removing a copy of a company used to switch rules off with ALTER TABLE, which made every other company wait until it was done.
   Now each rule skips itself, and only for the one transaction that makes or removes the copy. */

/* True only inside the functions of the table owner that copy or remove a company. The running app can write the setting, but it is never the owner. */
CREATE FUNCTION platform.copying() RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT coalesce(current_setting('modulyard.copying', true), '') = 'on' AND (SELECT pg_get_userbyid(c.relowner) = current_user FROM pg_class c WHERE c.oid = 'platform.company'::regclass)
$$;

/* Adds that to every rule that does not have it yet. Runs after the updates of all modules, so nobody who writes a rule has to think of it. */
CREATE FUNCTION platform.rules_skip_copies() RETURNS void LANGUAGE plpgsql SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    r record;
    made text;
BEGIN
    FOR r IN SELECT g.oid, g.tgname, g.tgrelid::regclass AS tab, g.tgqual IS NOT NULL AS conditional FROM pg_trigger g JOIN platform.company_tables() t ON t.tab = g.tgrelid
              WHERE NOT g.tgisinternal AND pg_get_triggerdef(g.oid) NOT LIKE '%platform.copying()%' ORDER BY g.tgrelid, g.tgname LOOP
        made := pg_get_triggerdef(r.oid);
        made := CASE WHEN r.conditional
            THEN regexp_replace(regexp_replace(made, ' WHEN \(', ' WHEN (NOT platform.copying() AND ('), '\) EXECUTE FUNCTION ', ')) EXECUTE FUNCTION ')
            ELSE regexp_replace(made, ' EXECUTE FUNCTION ', ' WHEN (NOT platform.copying()) EXECUTE FUNCTION ') END;
        EXECUTE format('DROP TRIGGER %I ON %s', r.tgname, r.tab);
        EXECUTE made;
    END LOOP;
END $$;

/* Same name and use as before. The moment no longer matters: a copy only adds rows and fills in references, and removing only takes away. */
CREATE OR REPLACE FUNCTION platform.rules(tables oid[], moment int, active boolean) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_catalog.pg_trigger g WHERE g.tgrelid = ANY (tables) AND NOT g.tgisinternal AND pg_catalog.pg_get_triggerdef(g.oid) NOT LIKE '%platform.copying()%') THEN
        RAISE EXCEPTION 'Some rules do not know about copies yet. Restart the app';
    END IF;
    PERFORM pg_catalog.set_config('modulyard.copying', CASE WHEN active THEN 'off' ELSE 'on' END, true);
END $$;

REVOKE ALL ON FUNCTION platform.rules_skip_copies() FROM PUBLIC;
