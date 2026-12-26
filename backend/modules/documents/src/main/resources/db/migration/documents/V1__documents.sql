CALL platform.open_module_schema('documents');

CREATE TABLE documents.type (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    remind_days integer NOT NULL DEFAULT 30 CHECK (remind_days BETWEEN 0 AND 365),
    note        text,
    UNIQUE (company_id, id)
);
CREATE TABLE documents.folder (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    parent_id      uuid,
    -- When this is on, rules of the folders above do not count here or below.
    own_rules_only boolean NOT NULL DEFAULT false,
    note           text,
    UNIQUE (company_id, id),
    CHECK (parent_id <> id),
    FOREIGN KEY (company_id, parent_id) REFERENCES documents.folder (company_id, id)
);
CREATE TABLE documents.document (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    name           text    NOT NULL CHECK (btrim(name) <> ''),
    folder_id      uuid    NOT NULL,
    type_id        uuid,
    tags           text[],
    state          text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'REVIEW', 'APPROVED', 'CHANGES')),
    -- Whoever sends a document for review does not approve it.
    sent_by        uuid REFERENCES platform.app_user,
    expires_on     date,
    remind_days    integer CHECK (remind_days BETWEEN 0 AND 365),
    note           text,
    -- The newest version, repeated here so lists need no join.
    file_name      text,
    kind           text,
    version_number integer NOT NULL DEFAULT 1,
    version_id     uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, folder_id) REFERENCES documents.folder (company_id, id),
    FOREIGN KEY (company_id, type_id) REFERENCES documents.type (company_id, id)
);
CREATE TABLE documents.version (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    document_id   uuid        NOT NULL,
    number        integer     NOT NULL,
    file_name     text        NOT NULL CHECK (btrim(file_name) <> '' AND length(file_name) <= 255),
    kind          text        NOT NULL,
    size          bigint      NOT NULL,
    sha256        bytea       NOT NULL,
    -- Where the contents are kept. A restored version points at the same contents.
    file_id       uuid        NOT NULL,
    note          text        CHECK (length(note) <= 2000),
    user_id       uuid        REFERENCES platform.app_user,
    created_at    timestamptz NOT NULL DEFAULT now(),
    text_state    text        NOT NULL CHECK (text_state IN ('WAITING', 'READY', 'NONE', 'FAILED')),
    preview_state text        NOT NULL CHECK (preview_state IN ('WAITING', 'READY', 'NONE', 'FAILED')),
    preview_id    uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, document_id, number),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id)
);
ALTER TABLE documents.document ADD FOREIGN KEY (company_id, version_id) REFERENCES documents.version (company_id, id) DEFERRABLE INITIALLY DEFERRED;
-- Apart from the versions, so lists of versions stay small.
CREATE TABLE documents.version_text (
    company_id uuid NOT NULL REFERENCES platform.company,
    version_id uuid NOT NULL,
    text       text NOT NULL DEFAULT '',
    PRIMARY KEY (company_id, version_id),
    FOREIGN KEY (company_id, version_id) REFERENCES documents.version (company_id, id)
);

-- Who may open, change or manage a folder with all below it, or one document.
CREATE TABLE documents.access_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    folder_id   uuid,
    document_id uuid,
    person_id   uuid,
    role_id     uuid,
    everyone    boolean NOT NULL DEFAULT false,
    -- 1 open, 2 change, 3 manage access
    level       integer NOT NULL CHECK (level BETWEEN 1 AND 3),
    CHECK (num_nonnulls(folder_id, document_id) = 1),
    CHECK (num_nonnulls(person_id, role_id) + everyone::int = 1),
    FOREIGN KEY (company_id, folder_id) REFERENCES documents.folder (company_id, id),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id),
    -- Somebody who leaves the company, or a role that is removed, takes its rules along.
    FOREIGN KEY (company_id, person_id) REFERENCES platform.membership (company_id, user_id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX ON documents.access_rule (company_id, folder_id, document_id, person_id, role_id) NULLS NOT DISTINCT;

-- The other record can be of any module, so there is no key to it.
CREATE TABLE documents.record_link (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    document_id uuid        NOT NULL,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    user_id     uuid        REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, document_id, record_type, record_id),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id)
);

CREATE TABLE documents.shared_link (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    document_id   uuid        NOT NULL,
    label         text        NOT NULL CHECK (btrim(label) <> '' AND length(label) <= 200),
    token_hash    bytea       NOT NULL UNIQUE,
    password_hash text,
    made_by       uuid        NOT NULL REFERENCES platform.app_user,
    made_at       timestamptz NOT NULL DEFAULT now(),
    ends_at       timestamptz NOT NULL,
    stopped_at    timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id)
);
CREATE TABLE documents.link_visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    link_id    uuid        NOT NULL,
    what       text        NOT NULL CHECK (what IN ('OPENED', 'DOWNLOADED', 'WRONG_PASSWORD')),
    address    text        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, link_id) REFERENCES documents.shared_link (company_id, id)
);

CREATE TABLE documents.template (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    title      text NOT NULL,
    text       text NOT NULL,
    type_id    uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, type_id) REFERENCES documents.type (company_id, id)
);
-- So nobody is reminded twice of the same date.
CREATE TABLE documents.reminder (
    company_id  uuid NOT NULL REFERENCES platform.company,
    document_id uuid NOT NULL,
    expires_on  date NOT NULL,
    kind        text NOT NULL CHECK (kind IN ('SOON', 'EXPIRED')),
    PRIMARY KEY (company_id, document_id, expires_on, kind),
    FOREIGN KEY (company_id, document_id) REFERENCES documents.document (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['type', 'folder', 'document', 'template'] LOOP
        CALL platform.make_record_table(('documents.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'documents' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('documents.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON documents.folder (company_id, parent_id);
CREATE INDEX ON documents.document (company_id, folder_id, name) WHERE archived_at IS NULL;
CREATE INDEX ON documents.document (company_id, owner_id);
CREATE INDEX ON documents.document (company_id, expires_on) WHERE archived_at IS NULL;
CREATE INDEX ON documents.document (company_id, version_id);
CREATE INDEX ON documents.document USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON documents.version_text USING gin (text platform.gin_trgm_ops);
CREATE INDEX ON documents.access_rule (company_id, document_id) WHERE document_id IS NOT NULL;
CREATE INDEX ON documents.record_link (company_id, record_type, record_id);
CREATE INDEX ON documents.shared_link (company_id, document_id);
CREATE INDEX ON documents.link_visit (company_id, link_id, id DESC);

-- A stored version stays as it was. Only what the background work finds out may be added.
REVOKE UPDATE ON documents.version FROM modulyard_app;
GRANT UPDATE (text_state, preview_state, preview_id) ON documents.version TO modulyard_app;

-- Who may open what. The functions belong to the owner of the tables, so they can read all rules of the company they are asked about.
-- The rules below use them, which closes every road to a document at once: lists, search, downloads, exports and the API.

CREATE FUNCTION documents.key_role() RETURNS uuid LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT nullif(current_setting('modulyard.key_role', true), '')::uuid $$;

-- An API key is not the person who made it, so what that person owns does not count.
CREATE FUNCTION documents.me() RETURNS uuid LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT CASE WHEN documents.key_role() IS NULL THEN platform.acting_user() END $$;

CREATE FUNCTION documents.is_owner(person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT 1 FROM platform.membership m JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id
                    WHERE m.company_id = platform.current_company() AND m.user_id = person AND m.active AND r.owner) $$;

CREATE FUNCTION documents.roles_of(person uuid) RETURNS uuid[] LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce(array_agg(mr.role_id), '{}') FROM platform.membership m JOIN platform.membership_role mr ON mr.membership_id = m.id
     WHERE m.company_id = platform.current_company() AND m.user_id = person AND m.active $$;

-- The system itself, an owner of the company, or our own code after it checked the person.
CREATE FUNCTION documents.sees_all() RETURNS boolean LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp AS $$
    SELECT platform.current_company() IS NOT NULL AND (platform.acting_user() IS NULL OR coalesce(current_setting('documents.everything', true), '') = 'on'
        OR (documents.key_role() IS NULL AND documents.is_owner(platform.acting_user()))) $$;

-- What rules and folder owners give, folder by folder, from the top down.
CREATE FUNCTION documents.folder_levels(person uuid, roles uuid[]) RETURNS TABLE (folder_id uuid, level integer) LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH RECURSIVE given AS (
        SELECT r.folder_id, max(r.level) AS level FROM documents.access_rule r
         WHERE r.company_id = platform.current_company() AND r.folder_id IS NOT NULL AND (r.everyone OR r.person_id = person OR r.role_id = ANY(roles)) GROUP BY 1),
    own AS (
        SELECT f.id, f.parent_id, f.own_rules_only, CASE WHEN f.owner_id = person THEN 3 ELSE coalesce(g.level, 0) END AS level
          FROM documents.folder f LEFT JOIN given g ON g.folder_id = f.id WHERE f.company_id = platform.current_company()),
    reach AS (
        SELECT id, level, 1 AS depth FROM own WHERE parent_id IS NULL
        UNION ALL
        SELECT o.id, CASE WHEN o.own_rules_only THEN o.level ELSE greatest(o.level, r.level) END, r.depth + 1 FROM reach r JOIN own o ON o.parent_id = r.id WHERE r.depth < 50)
    SELECT id, level FROM reach WHERE level > 0 $$;

CREATE FUNCTION documents.my_folder_levels() RETURNS TABLE (folder_id uuid, level integer) LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE person uuid := platform.acting_user(); key uuid := documents.key_role(); roles uuid[];
BEGIN
    IF documents.sees_all() THEN RETURN QUERY SELECT f.id, 3 FROM documents.folder f WHERE f.company_id = platform.current_company(); RETURN; END IF;
    roles := documents.roles_of(person);
    IF key IS NULL THEN RETURN QUERY SELECT * FROM documents.folder_levels(person, roles);
    ELSIF documents.is_owner(person) OR key = ANY(roles) THEN RETURN QUERY SELECT * FROM documents.folder_levels(NULL, ARRAY[key]);
    -- Never more than the person who made the key.
    ELSE RETURN QUERY SELECT k.folder_id, least(k.level, p.level) FROM documents.folder_levels(NULL, ARRAY[key]) k JOIN documents.folder_levels(person, roles) p ON p.folder_id = k.folder_id;
    END IF;
END $$;

-- What was given for single documents, apart from their folder.
CREATE FUNCTION documents.my_document_levels() RETURNS TABLE (document_id uuid, level integer) LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE person uuid := platform.acting_user(); key uuid := documents.key_role(); roles uuid[] := documents.roles_of(platform.acting_user());
BEGIN
    IF key IS NULL THEN RETURN QUERY
        SELECT r.document_id, r.level FROM documents.access_rule r
         WHERE r.company_id = platform.current_company() AND r.document_id IS NOT NULL AND (r.everyone OR r.person_id = person OR r.role_id = ANY(roles))
        UNION ALL
        SELECT a.record_id, 1 FROM platform.approval a WHERE a.company_id = platform.current_company() AND a.approver_id = person AND a.state = 'WAITING' AND a.record_type = 'documents.document';
    ELSIF documents.is_owner(person) OR key = ANY(roles) THEN RETURN QUERY
        SELECT r.document_id, r.level FROM documents.access_rule r WHERE r.company_id = platform.current_company() AND r.document_id IS NOT NULL AND (r.everyone OR r.role_id = key);
    END IF;
END $$;

CREATE FUNCTION documents.my_folders(least_level integer) RETURNS SETOF uuid LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT folder_id FROM documents.my_folder_levels() WHERE level >= least_level $$;
CREATE FUNCTION documents.my_documents(least_level integer) RETURNS SETOF uuid LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT document_id FROM documents.my_document_levels() WHERE level >= least_level $$;

-- 0 when the person may not open it, or when it does not exist.
CREATE FUNCTION documents.folder_level(folder uuid) RETURNS integer LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT coalesce((SELECT level FROM documents.my_folder_levels() WHERE folder_id = folder), 0) $$;
CREATE FUNCTION documents.document_level(document uuid) RETURNS integer LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce((SELECT CASE WHEN documents.sees_all() OR d.owner_id = documents.me() THEN 3 ELSE greatest(documents.folder_level(d.folder_id),
             (SELECT max(l.level) FROM documents.my_document_levels() l WHERE l.document_id = d.id)) END
      FROM documents.document d WHERE d.id = document AND d.company_id = platform.current_company()), 0) $$;

-- Everybody who can open one document or folder, with each reason. Follows the same rules, starting from the other side.
CREATE FUNCTION documents.who(about_document uuid, about_folder uuid) RETURNS TABLE (person_id uuid, level integer, why text, role_id uuid, folder_id uuid) LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH RECURSIVE about AS (
        SELECT d.folder_id, d.owner_id, 'documents.document.view' AS permission FROM documents.document d WHERE d.id = about_document AND d.company_id = platform.current_company()
        UNION ALL SELECT f.id, f.owner_id, 'documents.folder.view' FROM documents.folder f WHERE f.id = about_folder AND f.company_id = platform.current_company()),
    above AS (
        SELECT f.id, f.parent_id, f.own_rules_only, f.owner_id, 1 AS depth FROM documents.folder f JOIN about a ON f.id = a.folder_id AND f.company_id = platform.current_company()
        UNION ALL
        SELECT f.id, f.parent_id, f.own_rules_only, f.owner_id, a.depth + 1 FROM above a JOIN documents.folder f ON f.id = a.parent_id AND f.company_id = platform.current_company() WHERE NOT a.own_rules_only AND a.depth < 50),
    people AS (
        SELECT m.id, m.user_id, m.department_id, m.branch_id, documents.is_owner(m.user_id) AS owner FROM platform.membership m WHERE m.company_id = platform.current_company() AND m.active),
    rules AS (
        SELECT r.* FROM documents.access_rule r JOIN above a ON a.id = r.folder_id WHERE r.company_id = platform.current_company()
        UNION ALL SELECT r.* FROM documents.access_rule r WHERE r.document_id = about_document AND r.company_id = platform.current_company()),
    given AS (
        SELECT p.user_id, 3 AS level, 'COMPANY_OWNER' AS why, NULL::uuid AS role_id, NULL::uuid AS folder_id FROM people p WHERE p.owner
        UNION ALL SELECT d.owner_id, 3, 'DOCUMENT_OWNER', NULL, NULL FROM documents.document d WHERE d.id = about_document AND d.company_id = platform.current_company()
        UNION ALL SELECT a.owner_id, 3, 'FOLDER_OWNER', NULL, a.id FROM above a
        UNION ALL SELECT p.user_id, r.level, CASE WHEN r.everyone THEN 'EVERYONE' WHEN r.role_id IS NOT NULL THEN 'ROLE' ELSE 'PERSON' END, r.role_id, r.folder_id FROM rules r JOIN people p
            ON r.everyone OR r.person_id = p.user_id OR EXISTS (SELECT 1 FROM platform.membership_role mr WHERE mr.membership_id = p.id AND mr.role_id = r.role_id)
        UNION ALL SELECT a.approver_id, 1, 'APPROVER', NULL, NULL FROM platform.approval a
            WHERE a.company_id = platform.current_company() AND a.record_type = 'documents.document' AND a.record_id = about_document AND a.state = 'WAITING')
    SELECT g.user_id, g.level, g.why, g.role_id, g.folder_id FROM given g JOIN people p ON p.user_id = g.user_id CROSS JOIN about a
     -- A rule gives nothing to somebody whose role leaves documents out.
     WHERE p.owner OR EXISTS (
        SELECT 1 FROM platform.membership_role mr JOIN platform.role_permission rp ON rp.role_id = mr.role_id AND rp.permission = a.permission
          LEFT JOIN people o ON o.user_id = a.owner_id
         WHERE mr.membership_id = p.id AND (rp.scope = 'ALL' OR a.owner_id = p.user_id OR (rp.scope = 'TEAM' AND o.department_id = p.department_id) OR (rp.scope = 'BRANCH' AND o.branch_id = p.branch_id))) $$;

-- Searching text would be slow behind the rules, as the index cannot be used there. This gives only the numbers of versions; whoever asks still has to be let in to the document.
CREATE FUNCTION documents.versions_saying(pattern text) RETURNS SETOF uuid LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
    AS $$ SELECT version_id FROM documents.version_text WHERE company_id = platform.current_company() AND text ILIKE pattern $$;

-- The folder itself and all folders above it, whoever may see them.
CREATE FUNCTION documents.folder_path(folder uuid) RETURNS SETOF uuid LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    WITH RECURSIVE up AS (
        SELECT f.id, f.parent_id, 1 AS depth FROM documents.folder f WHERE f.id = folder AND f.company_id = platform.current_company()
        UNION ALL SELECT f.id, f.parent_id, u.depth + 1 FROM up u JOIN documents.folder f ON f.id = u.parent_id AND f.company_id = platform.current_company() WHERE u.depth < 50)
    SELECT id FROM up $$;

-- Restrictive: they come on top of the rule that keeps companies apart.
CREATE POLICY may_open ON documents.folder AS RESTRICTIVE FOR SELECT USING ((SELECT documents.sees_all()) OR owner_id = (SELECT documents.me())
    OR id IN (SELECT documents.my_folders(1)) OR (NOT own_rules_only AND parent_id IN (SELECT documents.my_folders(1))));
CREATE POLICY may_add ON documents.folder AS RESTRICTIVE FOR INSERT WITH CHECK ((SELECT documents.sees_all()) OR parent_id IS NULL OR parent_id IN (SELECT documents.my_folders(2)));
CREATE POLICY may_change ON documents.folder AS RESTRICTIVE FOR UPDATE USING ((SELECT documents.sees_all()) OR id IN (SELECT documents.my_folders(2)));
CREATE POLICY may_delete ON documents.folder AS RESTRICTIVE FOR DELETE USING ((SELECT documents.sees_all()) OR id IN (SELECT documents.my_folders(3)));

CREATE POLICY may_open ON documents.document AS RESTRICTIVE FOR SELECT USING ((SELECT documents.sees_all()) OR owner_id = (SELECT documents.me())
    OR folder_id IN (SELECT documents.my_folders(1)) OR id IN (SELECT documents.my_documents(1)));
CREATE POLICY may_add ON documents.document AS RESTRICTIVE FOR INSERT WITH CHECK ((SELECT documents.sees_all()) OR folder_id IN (SELECT documents.my_folders(2)));
CREATE POLICY may_change ON documents.document AS RESTRICTIVE FOR UPDATE USING ((SELECT documents.sees_all()) OR owner_id = (SELECT documents.me())
    OR folder_id IN (SELECT documents.my_folders(2)) OR id IN (SELECT documents.my_documents(2)));
CREATE POLICY may_delete ON documents.document AS RESTRICTIVE FOR DELETE USING ((SELECT documents.sees_all()) OR documents.document_level(id) >= 3);

-- Everything that belongs to a document follows it.
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['version', 'record_link', 'shared_link', 'reminder'] LOOP
        EXECUTE format('CREATE POLICY may_open ON documents.%I AS RESTRICTIVE FOR SELECT USING (EXISTS (SELECT 1 FROM documents.document d WHERE d.id = document_id))', name);
        EXECUTE format('CREATE POLICY may_add ON documents.%I AS RESTRICTIVE FOR INSERT WITH CHECK (documents.document_level(document_id) >= 2)', name);
        EXECUTE format('CREATE POLICY may_change ON documents.%I AS RESTRICTIVE FOR UPDATE USING (documents.document_level(document_id) >= 2)', name);
        EXECUTE format('CREATE POLICY may_delete ON documents.%I AS RESTRICTIVE FOR DELETE USING (documents.document_level(document_id) >= 2)', name);
    END LOOP;
END $$;
CREATE POLICY may_open ON documents.version_text AS RESTRICTIVE USING (EXISTS (SELECT 1 FROM documents.version v WHERE v.id = version_id));
CREATE POLICY may_open ON documents.link_visit AS RESTRICTIVE USING (EXISTS (SELECT 1 FROM documents.shared_link l WHERE l.id = link_id));

CREATE POLICY may_open ON documents.access_rule AS RESTRICTIVE FOR SELECT USING (EXISTS (SELECT 1 FROM documents.folder f WHERE f.id = folder_id) OR EXISTS (SELECT 1 FROM documents.document d WHERE d.id = document_id));
CREATE POLICY may_add ON documents.access_rule AS RESTRICTIVE FOR INSERT WITH CHECK (greatest(documents.folder_level(folder_id), documents.document_level(document_id)) >= 3);
CREATE POLICY may_change ON documents.access_rule AS RESTRICTIVE FOR UPDATE USING (greatest(documents.folder_level(folder_id), documents.document_level(document_id)) >= 3);
CREATE POLICY may_delete ON documents.access_rule AS RESTRICTIVE FOR DELETE USING (greatest(documents.folder_level(folder_id), documents.document_level(document_id)) >= 3);
