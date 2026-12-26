-- History is kept for ever, except where the law says that a person's details must go.
CREATE FUNCTION platform.forget(ids uuid[]) RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = platform, pg_temp AS $$
DECLARE mine uuid := platform.current_company();
BEGIN
    DELETE FROM platform.record_history WHERE company_id = mine AND record_id = ANY(ids);
    DELETE FROM platform.record_version WHERE company_id = mine AND record_id = ANY(ids);
    DELETE FROM platform.record_comment WHERE company_id = mine AND record_id = ANY(ids);
    DELETE FROM platform.record_task WHERE company_id = mine AND record_id = ANY(ids);
    DELETE FROM platform.notification WHERE company_id = mine AND record_id = ANY(ids);
END $$;
REVOKE ALL ON FUNCTION platform.forget FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform.forget TO modulyard_app;
