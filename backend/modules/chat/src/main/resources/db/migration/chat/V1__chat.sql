CALL platform.open_module_schema('chat');

-- PUBLIC: everyone who may use team chat can read it. ANNOUNCEMENT: the same, and only its managers start messages.
-- PRIVATE, GROUP and DIRECT: only the people in it, whatever their role in the company.
CREATE TABLE chat.channel (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    kind        text        NOT NULL CHECK (kind IN ('PUBLIC', 'ANNOUNCEMENT', 'PRIVATE', 'GROUP', 'DIRECT')),
    name        text        CHECK (btrim(name) <> '' AND length(name) <= 80),
    topic       text        CHECK (length(topic) <= 500),
    -- The two people of a direct chat, so they never get a second one.
    direct_key  text,
    -- What it is about. It can be of any module, so there is no key to it.
    record_type text,
    record_id   uuid,
    -- The last number given to a message, and to any change of one. Both are only raised while this row is locked.
    last_seq    bigint      NOT NULL DEFAULT 0,
    last_change bigint      NOT NULL DEFAULT 0,
    last_at     timestamptz NOT NULL DEFAULT now(),
    created_by  uuid        NOT NULL REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now(),
    archived_at timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, direct_key),
    CHECK ((kind = 'DIRECT') = (direct_key IS NOT NULL)),
    CHECK (kind IN ('GROUP', 'DIRECT') OR name IS NOT NULL),
    CHECK ((record_type IS NULL) = (record_id IS NULL))
);
-- Private names may repeat: saying that one is taken would give it away.
CREATE UNIQUE INDEX channel_open_name ON chat.channel (company_id, lower(name)) WHERE kind IN ('PUBLIC', 'ANNOUNCEMENT') AND archived_at IS NULL;
CREATE INDEX ON chat.channel (company_id, record_type, record_id) WHERE record_id IS NOT NULL;

-- Somebody who left keeps the row, so it stays known why they once had access.
CREATE TABLE chat.member (
    company_id  uuid        NOT NULL,
    channel_id  uuid        NOT NULL,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    manager     boolean     NOT NULL DEFAULT false,
    how         text        NOT NULL CHECK (how IN ('STARTED', 'ADDED', 'JOINED', 'EVERYONE')),
    added_by    uuid        REFERENCES platform.app_user,
    joined_at   timestamptz NOT NULL DEFAULT now(),
    left_at     timestamptz,
    read_seq    bigint      NOT NULL DEFAULT 0,
    notify      text        NOT NULL CHECK (notify IN ('ALL', 'MENTIONS', 'NOTHING')),
    muted_until timestamptz,
    PRIMARY KEY (company_id, channel_id, user_id),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id)
);
CREATE INDEX ON chat.member (company_id, user_id) WHERE left_at IS NULL;

CREATE TABLE chat.message (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL,
    channel_id     uuid        NOT NULL,
    seq            bigint      NOT NULL,
    change         bigint      NOT NULL,
    user_id        uuid        NOT NULL REFERENCES platform.app_user,
    -- Made by the browser. Sending again after a lost answer finds the message instead of adding it twice.
    client_id      uuid        NOT NULL,
    text           text        NOT NULL CHECK (length(text) <= 10000),
    reply_to       uuid,
    reply_count    integer     NOT NULL DEFAULT 0,
    last_reply_seq bigint,
    last_reply_at  timestamptz,
    created_at     timestamptz NOT NULL DEFAULT now(),
    edited_at      timestamptz,
    deleted_at     timestamptz,
    pinned_at      timestamptz,
    pinned_by      uuid        REFERENCES platform.app_user,
    UNIQUE (company_id, channel_id, id),
    UNIQUE (company_id, channel_id, seq),
    UNIQUE (company_id, user_id, client_id),
    CHECK (deleted_at IS NULL OR text = ''),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id),
    FOREIGN KEY (company_id, channel_id, reply_to) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.message (company_id, channel_id, seq DESC) WHERE reply_to IS NULL;
CREATE INDEX ON chat.message (company_id, channel_id, change);
CREATE INDEX ON chat.message (company_id, reply_to, seq) WHERE reply_to IS NOT NULL;
CREATE INDEX ON chat.message (company_id, channel_id, pinned_at DESC) WHERE pinned_at IS NOT NULL;
CREATE INDEX ON chat.message (company_id, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX ON chat.message USING gin (text platform.gin_trgm_ops);

CREATE TABLE chat.mention (
    company_id uuid   NOT NULL,
    channel_id uuid   NOT NULL,
    message_id uuid   NOT NULL,
    user_id    uuid   NOT NULL REFERENCES platform.app_user,
    seq        bigint NOT NULL,
    in_thread  boolean NOT NULL,
    PRIMARY KEY (company_id, message_id, user_id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.mention (company_id, user_id, channel_id, seq);

CREATE TABLE chat.reaction (
    company_id uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    message_id uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    emoji      text        NOT NULL CHECK (length(emoji) <= 16),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, message_id, emoji, user_id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);

-- A file without a message was chosen, but not sent yet. Only whoever chose it can open it.
CREATE TABLE chat.file (
    id           uuid PRIMARY KEY,
    company_id   uuid        NOT NULL,
    channel_id   uuid        NOT NULL,
    message_id   uuid,
    user_id      uuid        NOT NULL REFERENCES platform.app_user,
    name         text        NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 200),
    content_type text        NOT NULL,
    look         text        NOT NULL CHECK (look IN ('IMAGE', 'VOICE', 'PDF', 'FILE')),
    size         bigint      NOT NULL,
    seconds      integer     CHECK (seconds BETWEEN 0 AND 600),
    created_at   timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.file (company_id, message_id);
CREATE INDEX ON chat.file (company_id, channel_id, created_at DESC);

-- The number of a record and nothing else about it: each reader's own rights decide what they see.
CREATE TABLE chat.record_link (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL,
    channel_id  uuid        NOT NULL,
    message_id  uuid        NOT NULL,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    -- What the message was turned into, or null when the record was only shared.
    made        text        CHECK (made IN ('TASK', 'TICKET', 'NOTE')),
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.record_link (company_id, message_id);
CREATE INDEX ON chat.record_link (company_id, record_type, record_id);

CREATE TABLE chat.saved (
    company_id uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    channel_id uuid        NOT NULL,
    message_id uuid        NOT NULL,
    saved_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, user_id, message_id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);

-- Who follows the answers to a message, and how far they have read them.
CREATE TABLE chat.thread_reader (
    company_id uuid    NOT NULL,
    channel_id uuid    NOT NULL,
    root_id    uuid    NOT NULL,
    user_id    uuid    NOT NULL REFERENCES platform.app_user,
    read_seq   bigint  NOT NULL DEFAULT 0,
    following  boolean NOT NULL DEFAULT true,
    PRIMARY KEY (company_id, root_id, user_id),
    FOREIGN KEY (company_id, channel_id, root_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.thread_reader (company_id, user_id) WHERE following;

-- One alert for each person and place, a chat or a thread. The next one comes only after they have read it.
CREATE TABLE chat.alert (
    company_id uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    place_id   uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    root_id    uuid,
    message_id uuid        NOT NULL,
    seq        bigint      NOT NULL,
    strength   integer     NOT NULL,
    due_at     timestamptz NOT NULL,
    sent_at    timestamptz,
    PRIMARY KEY (company_id, user_id, place_id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE INDEX ON chat.alert (company_id, channel_id, due_at) WHERE sent_at IS NULL;

CREATE TABLE chat.person (
    company_id uuid NOT NULL REFERENCES platform.company,
    user_id    uuid NOT NULL REFERENCES platform.app_user,
    quiet_from time,
    quiet_to   time,
    time_zone  text NOT NULL,
    PRIMARY KEY (company_id, user_id),
    CHECK ((quiet_from IS NULL) = (quiet_to IS NULL) AND quiet_from IS DISTINCT FROM quiet_to OR quiet_from IS NULL AND quiet_to IS NULL)
);

CREATE TABLE chat.note (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    text       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('chat.note');
CREATE INDEX ON chat.note (company_id, owner_id);

DO $$
DECLARE name text;
BEGIN
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'chat' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('chat.' || name)::regclass);
    END LOOP;
END $$;

-- Who may read what. These functions belong to the owner of the tables, so they can look at all chats of the company they are asked about.
-- The rules below use them. So no list, search, report, export or mistake in our code shows a private chat to somebody outside it, owners of the company included.

CREATE FUNCTION chat.may_use(person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (
        SELECT 1 FROM platform.membership m JOIN platform.company c ON c.id = m.company_id
          JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id
         WHERE m.company_id = platform.current_company() AND m.user_id = person AND m.active AND NOT 'chat' = ANY (c.modules_off)
           AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = 'chat.message.create'))) $$;

CREATE FUNCTION chat.may_read(channel uuid, person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT chat.may_use(person) AND EXISTS (
        SELECT 1 FROM chat.channel c WHERE c.company_id = platform.current_company() AND c.id = channel AND (c.kind IN ('PUBLIC', 'ANNOUNCEMENT')
            OR EXISTS (SELECT 1 FROM chat.member m WHERE m.company_id = c.company_id AND m.channel_id = c.id AND m.user_id = person AND m.left_at IS NULL))) $$;

-- An API key reads no chats at all, also not those of the person who made it.
CREATE FUNCTION chat.my_channels() RETURNS SETOF uuid LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE me uuid := platform.acting_user(); company uuid := platform.current_company();
BEGIN
    IF me IS NULL OR coalesce(current_setting('modulyard.key_role', true), '') <> '' OR NOT chat.may_use(me) THEN RETURN; END IF;
    RETURN QUERY SELECT c.id FROM chat.channel c WHERE c.company_id = company AND c.kind IN ('PUBLIC', 'ANNOUNCEMENT')
        UNION SELECT m.channel_id FROM chat.member m WHERE m.company_id = company AND m.user_id = me AND m.left_at IS NULL;
END $$;

-- Background work of the app itself, such as sending alerts. Never a request of a person.
CREATE FUNCTION chat.is_system() RETURNS boolean LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp
    AS $$ SELECT platform.current_company() IS NOT NULL AND platform.acting_user() IS NULL $$;

-- A chat I just started, before its first person is in it.
CREATE FUNCTION chat.is_new(channel uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT 1 FROM chat.channel c WHERE c.company_id = platform.current_company() AND c.id = channel AND c.created_by = platform.acting_user())
       AND NOT EXISTS (SELECT 1 FROM chat.member m WHERE m.company_id = platform.current_company() AND m.channel_id = channel) $$;

-- Restrictive: they come on top of the rule that keeps companies apart.
CREATE POLICY may_read ON chat.channel AS RESTRICTIVE FOR SELECT USING ((SELECT chat.is_system()) OR id IN (SELECT chat.my_channels()));
CREATE POLICY may_add ON chat.channel AS RESTRICTIVE FOR INSERT WITH CHECK ((SELECT chat.is_system()) OR created_by = (SELECT platform.acting_user()));
CREATE POLICY may_change ON chat.channel AS RESTRICTIVE FOR UPDATE USING ((SELECT chat.is_system()) OR id IN (SELECT chat.my_channels()));
CREATE POLICY may_delete ON chat.channel AS RESTRICTIVE FOR DELETE USING ((SELECT chat.is_system()));

CREATE POLICY may_read ON chat.member AS RESTRICTIVE FOR SELECT USING ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels()));
CREATE POLICY may_add ON chat.member AS RESTRICTIVE FOR INSERT WITH CHECK ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels())
    OR (user_id = (SELECT platform.acting_user()) AND chat.is_new(channel_id)));
CREATE POLICY may_change ON chat.member AS RESTRICTIVE FOR UPDATE USING ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels()));
CREATE POLICY may_delete ON chat.member AS RESTRICTIVE FOR DELETE USING ((SELECT chat.is_system()));

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['message', 'mention', 'reaction', 'file', 'record_link', 'saved', 'thread_reader', 'alert'] LOOP
        EXECUTE format('CREATE POLICY may_read ON chat.%I AS RESTRICTIVE USING ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels()))', name);
    END LOOP;
END $$;
CREATE POLICY mine ON chat.saved AS RESTRICTIVE USING ((SELECT chat.is_system()) OR user_id = (SELECT platform.acting_user()));
CREATE POLICY sent_or_mine ON chat.file AS RESTRICTIVE USING ((SELECT chat.is_system()) OR message_id IS NOT NULL OR user_id = (SELECT platform.acting_user()));

-- Searching behind the rules would be slow, as the index cannot be used there. So this looks only in chats the person may read,
-- and gives only the numbers of messages. EXECUTE makes a plan for the words at hand: an index for rare ones, the newest first for common ones.
CREATE FUNCTION chat.messages_saying(pattern text, only_in uuid, only_from uuid, most integer) RETURNS SETOF uuid LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE channels uuid[] := ARRAY(SELECT id FROM chat.my_channels() id WHERE only_in IS NULL OR id = only_in);
BEGIN
    RETURN QUERY EXECUTE 'SELECT m.id FROM chat.message m WHERE m.company_id = $1 AND m.channel_id = ANY ($2) AND m.deleted_at IS NULL AND ($3 IS NULL OR m.user_id = $3) AND m.text ILIKE $4 ORDER BY m.created_at DESC LIMIT $5'
        USING platform.current_company(), channels, only_from, pattern, most;
    RETURN QUERY SELECT f.message_id FROM chat.file f WHERE f.company_id = platform.current_company() AND f.channel_id = ANY (channels) AND f.message_id IS NOT NULL
        AND (only_from IS NULL OR f.user_id = only_from) AND f.look <> 'VOICE' AND f.name ILIKE pattern ORDER BY f.created_at DESC LIMIT most;
END $$;

-- How far somebody has read a chat, or a thread in it.
CREATE FUNCTION chat.read_to(channel uuid, root uuid, person uuid) RETURNS bigint LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT coalesce(CASE WHEN root IS NULL THEN (SELECT m.read_seq FROM chat.member m WHERE m.company_id = platform.current_company() AND m.channel_id = channel AND m.user_id = person)
        ELSE (SELECT t.read_seq FROM chat.thread_reader t WHERE t.company_id = platform.current_company() AND t.root_id = root AND t.user_id = person) END, 0) $$;

-- When somebody's quiet hours end, or null when it is not quiet for them. The clock is the person's own, also when it is put forward or back.
CREATE FUNCTION chat.quiet_until(quiet_from time, quiet_to time, zone text, moment timestamptz) RETURNS timestamptz LANGUAGE sql STABLE SET search_path = pg_catalog, pg_temp AS $$
    SELECT CASE WHEN quiet_from < quiet_to AND l::time >= quiet_from AND l::time < quiet_to OR quiet_from > quiet_to AND l::time < quiet_to THEN (l::date + quiet_to) AT TIME ZONE zone
                WHEN quiet_from > quiet_to AND l::time >= quiet_from THEN (l::date + 1 + quiet_to) AT TIME ZONE zone END
      FROM (SELECT moment AT TIME ZONE zone AS l) x $$;

-- A channel always has somebody who can add people: when the last manager is gone, whoever is in it the longest.
CREATE FUNCTION chat.keep_manager(channel uuid) RETURNS void LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    UPDATE chat.member SET manager = true WHERE (company_id, channel_id, user_id) = (
        SELECT m.company_id, m.channel_id, m.user_id FROM chat.member m JOIN chat.channel c ON c.company_id = m.company_id AND c.id = m.channel_id
         WHERE m.company_id = platform.current_company() AND m.channel_id = channel AND m.left_at IS NULL AND c.kind IN ('PUBLIC', 'ANNOUNCEMENT', 'PRIVATE')
           AND NOT EXISTS (SELECT 1 FROM chat.member o WHERE o.company_id = m.company_id AND o.channel_id = m.channel_id AND o.left_at IS NULL AND o.manager)
         ORDER BY m.joined_at, m.user_id LIMIT 1) $$;

-- Somebody who no longer belongs to the company leaves its chats. If they are ever invited again, somebody has to add them again too.
-- Direct chats stay: they have no other people who could.
CREATE FUNCTION chat.forget(person uuid) RETURNS SETOF uuid LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE place uuid;
BEGIN
    IF EXISTS (SELECT 1 FROM platform.membership m WHERE m.company_id = platform.current_company() AND m.user_id = person) THEN RETURN; END IF;
    FOR place IN UPDATE chat.member m SET left_at = now(), manager = false FROM chat.channel c
                  WHERE m.company_id = platform.current_company() AND m.user_id = person AND m.left_at IS NULL AND c.company_id = m.company_id AND c.id = m.channel_id AND c.kind <> 'DIRECT' RETURNING m.channel_id LOOP
        PERFORM chat.keep_manager(place);
        RETURN NEXT place;
    END LOOP;
END $$;
