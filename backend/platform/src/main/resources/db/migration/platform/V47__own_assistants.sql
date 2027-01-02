/* A person's own AI assistant, such as Claude or ChatGPT, that may look things up as that person. */
CREATE TABLE platform.assistant (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    user_id uuid NOT NULL REFERENCES platform.app_user,
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    client text NOT NULL,
    sends_back_to text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    connected_at timestamptz,
    last_used_at timestamptz,
    UNIQUE (company_id, id)
);
CALL platform.protect_company_table('platform.assistant');
CREATE INDEX ON platform.assistant (company_id, user_id);

CREATE TABLE platform.assistant_token (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    assistant_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('CODE', 'ACCESS', 'REFRESH')),
    hash bytea NOT NULL UNIQUE,
    challenge text CHECK ((kind = 'CODE') = (challenge IS NOT NULL)),
    ends_at timestamptz NOT NULL,
    used_at timestamptz,
    FOREIGN KEY (company_id, assistant_id) REFERENCES platform.assistant (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('platform.assistant_token');
CREATE INDEX ON platform.assistant_token (assistant_id);

/* Such an assistant has no conversation in the app, so its suggestions belong to the person directly. */
ALTER TABLE platform.helper_suggestion ALTER COLUMN talk_id DROP NOT NULL,
    ADD COLUMN user_id uuid REFERENCES platform.app_user,
    ADD COLUMN assistant text,
    ADD COLUMN made_at timestamptz NOT NULL DEFAULT now(),
    ADD CHECK ((talk_id IS NULL) = (user_id IS NOT NULL) AND (user_id IS NULL) = (assistant IS NULL));
CREATE INDEX ON platform.helper_suggestion (company_id, user_id, id DESC) WHERE user_id IS NOT NULL;

/* A copy of the company is for trying things. No assistant has access to it. */
CREATE OR REPLACE FUNCTION platform.company_tables() RETURNS TABLE (tab oid, copied boolean) LANGUAGE sql STABLE AS $$
    WITH RECURSIVE t AS (
        SELECT c.oid, a.attnum FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'company_id'
         WHERE c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema')
    ), out AS (
        SELECT t.oid FROM t WHERE t.oid::regclass::text IN ('platform.job', 'platform.notification', 'platform.automation_run', 'platform.connection', 'platform.assistant', 'platform.assistant_token', 'platform.helper_suggestion')
            OR EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = t.oid AND a.attname IN ('token_hash', 'state_hash', 'sealed') AND NOT a.attisdropped)
        UNION
        -- What cannot exist without something that is left out is left out too.
        SELECT k.conrelid FROM out JOIN pg_constraint k ON k.contype = 'f' AND k.confrelid = out.oid AND k.conrelid <> out.oid
         WHERE k.conrelid IN (SELECT oid FROM t) AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey) AND a.attname <> 'company_id' AND NOT a.attnotnull)
    )
    SELECT t.oid, t.oid NOT IN (SELECT oid FROM out) FROM t
$$;
