-- A question to vote on, or a list to tick off together. The question is the text of the message.
CREATE TABLE chat.poll (
    message_id uuid        PRIMARY KEY,
    company_id uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    kind       text        NOT NULL CHECK (kind IN ('POLL', 'LIST')),
    many       boolean     NOT NULL,
    -- Nobody sees who chose what.
    secret     boolean     NOT NULL,
    closed_at  timestamptz,
    UNIQUE (company_id, message_id),
    FOREIGN KEY (company_id, channel_id, message_id) REFERENCES chat.message (company_id, channel_id, id)
);
CREATE TABLE chat.poll_option (
    id         uuid    PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    channel_id uuid    NOT NULL,
    message_id uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL CHECK (length(text) BETWEEN 1 AND 200),
    UNIQUE (company_id, message_id, id),
    FOREIGN KEY (company_id, message_id) REFERENCES chat.poll (company_id, message_id) ON DELETE CASCADE
);
CREATE TABLE chat.poll_vote (
    company_id uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    message_id uuid        NOT NULL,
    option_id  uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    voted_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, option_id, user_id),
    FOREIGN KEY (company_id, message_id, option_id) REFERENCES chat.poll_option (company_id, message_id, id) ON DELETE CASCADE
);
CREATE INDEX ON chat.poll_vote (company_id, message_id);
CREATE TABLE chat.later (
    id         uuid        PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL,
    channel_id uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    text       text        NOT NULL CHECK (length(text) BETWEEN 1 AND 10000),
    send_at    timestamptz NOT NULL,
    -- Why it could not be sent.
    problem    text,
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id)
);
CREATE INDEX ON chat.later (company_id, user_id);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['poll', 'poll_option', 'poll_vote', 'later'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'chat.' || name);
        EXECUTE format('CREATE POLICY may_read ON chat.%I AS RESTRICTIVE USING ((SELECT chat.is_system()) OR channel_id IN (SELECT chat.my_channels()))', name);
    END LOOP;
END $$;
CREATE POLICY mine ON chat.later AS RESTRICTIVE USING ((SELECT chat.is_system()) OR user_id = (SELECT platform.acting_user()));
