-- Another program that writes in one channel. It reads nothing.
CREATE TABLE chat.bot (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    name       text        NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 60),
    token_hash bytea       NOT NULL UNIQUE,
    added_by   uuid        NOT NULL REFERENCES platform.app_user,
    added_at   timestamptz NOT NULL DEFAULT now(),
    used_at    timestamptz,
    stopped_at timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id)
);
CREATE INDEX ON chat.bot (company_id, channel_id);
CALL platform.protect_company_table('chat.bot');
CREATE POLICY may_read ON chat.bot AS RESTRICTIVE USING ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels()));

-- For a bot, user_id is the person who added it. The name shown is that of the bot.
ALTER TABLE chat.message ADD COLUMN bot_id uuid, ADD FOREIGN KEY (company_id, bot_id) REFERENCES chat.bot (company_id, id);

-- Somebody from outside the company, who reads only the chats they were added to, until a day.
CREATE TABLE chat.guest (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    email      text        NOT NULL,
    user_id    uuid        REFERENCES platform.app_user,
    channel_id uuid        NOT NULL,
    until      timestamptz NOT NULL,
    invited_by uuid        NOT NULL REFERENCES platform.app_user,
    invited_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, email),
    UNIQUE (company_id, user_id),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id)
);
CALL platform.protect_company_table('chat.guest');

CREATE FUNCTION chat.is_guest(person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (SELECT 1 FROM chat.guest g WHERE g.company_id = platform.current_company() AND g.user_id = person) $$;
CREATE POLICY not_for_guests ON chat.guest AS RESTRICTIVE USING (NOT (SELECT coalesce(chat.is_guest(platform.acting_user()), false)));

CREATE OR REPLACE FUNCTION chat.may_use(person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT EXISTS (
        SELECT 1 FROM platform.membership m JOIN platform.company c ON c.id = m.company_id
          JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id
         WHERE m.company_id = platform.current_company() AND m.user_id = person AND m.active AND NOT 'chat' = ANY (c.modules_off)
           AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = 'chat.message.create')))
       AND NOT EXISTS (SELECT 1 FROM chat.guest g WHERE g.company_id = platform.current_company() AND g.user_id = person AND g.until <= now()) $$;

CREATE OR REPLACE FUNCTION chat.may_read(channel uuid, person uuid) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT chat.may_use(person) AND EXISTS (
        SELECT 1 FROM chat.channel c WHERE c.company_id = platform.current_company() AND c.id = channel AND ((c.kind IN ('PUBLIC', 'ANNOUNCEMENT') AND NOT chat.is_guest(person))
            OR EXISTS (SELECT 1 FROM chat.member m WHERE m.company_id = c.company_id AND m.channel_id = c.id AND m.user_id = person AND m.left_at IS NULL))) $$;

CREATE OR REPLACE FUNCTION chat.my_channels() RETURNS SETOF uuid LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE me uuid := platform.acting_user(); company uuid := platform.current_company();
BEGIN
    IF me IS NULL OR coalesce(current_setting('modulyard.key_role', true), '') <> '' OR NOT chat.may_use(me) THEN RETURN; END IF;
    RETURN QUERY SELECT c.id FROM chat.channel c WHERE c.company_id = company AND c.kind IN ('PUBLIC', 'ANNOUNCEMENT') AND NOT chat.is_guest(me)
        UNION SELECT m.channel_id FROM chat.member m WHERE m.company_id = company AND m.user_id = me AND m.left_at IS NULL;
END $$;

-- The invited person just joined the company: from here on they are a guest, and in the chat they were invited to.
CREATE FUNCTION chat.let_in(person uuid) RETURNS uuid LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE g chat.guest;
BEGIN
    UPDATE chat.guest x SET user_id = person FROM platform.app_user u
     WHERE u.id = person AND x.company_id = platform.current_company() AND x.user_id IS NULL AND x.email = u.email RETURNING x.* INTO g;
    IF g.id IS NULL THEN RETURN NULL; END IF;
    INSERT INTO chat.member (company_id, channel_id, user_id, how, added_by, notify) VALUES (g.company_id, g.channel_id, person, 'ADDED', g.invited_by, 'ALL')
        ON CONFLICT (company_id, channel_id, user_id) DO UPDATE SET how = 'ADDED', added_by = excluded.added_by, joined_at = now(), left_at = NULL, manager = false;
    RETURN g.channel_id;
END $$;
