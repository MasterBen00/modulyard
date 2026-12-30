-- Phones and browsers that show notifications while the app is closed.
CREATE TABLE platform.push_device (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    user_id     uuid        NOT NULL REFERENCES platform.app_user,
    name        text        NOT NULL,
    -- The address at the maker of the browser, and the two keys that only this browser can open messages with.
    endpoint    text        NOT NULL,
    public_key  text        NOT NULL,
    auth        text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    last_at     timestamptz,
    UNIQUE (company_id, user_id, endpoint)
);
CALL platform.protect_company_table('platform.push_device');
ALTER TABLE platform.membership ADD COLUMN push_about text[] NOT NULL DEFAULT '{MENTION,COMMENT,TASK,REMINDER,ALERT}';
