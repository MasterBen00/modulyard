-- Conversations with the AI helper. Only the person who had one can read it, and it is stored encrypted, so a copy of the company leaves it out.
CREATE TABLE platform.helper_talk (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    user_id uuid NOT NULL REFERENCES platform.app_user,
    sealed bytea NOT NULL,
    working_since timestamptz,
    run uuid,
    step text,
    error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id)
);
CALL platform.protect_company_table('platform.helper_talk');
CREATE INDEX ON platform.helper_talk (company_id, user_id, updated_at DESC);

/* A change the helper suggests. Nothing happens until the person says yes to exactly this. */
CREATE TABLE platform.helper_suggestion (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    talk_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('CREATE', 'CHANGE', 'ACTION')),
    record_type text NOT NULL,
    record_id uuid,
    version int,
    action text,
    title text NOT NULL,
    given jsonb NOT NULL DEFAULT '{}',
    shown jsonb NOT NULL DEFAULT '[]',
    status text NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING', 'DONE', 'REFUSED')),
    told boolean NOT NULL DEFAULT false,
    decided_at timestamptz,
    CHECK ((kind = 'CREATE' AND version IS NULL) OR (kind <> 'CREATE' AND record_id IS NOT NULL AND version IS NOT NULL)),
    CHECK ((kind = 'ACTION') = (action IS NOT NULL)),
    CHECK ((status = 'WAITING') = (decided_at IS NULL)),
    FOREIGN KEY (company_id, talk_id) REFERENCES platform.helper_talk (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('platform.helper_suggestion');
CREATE INDEX ON platform.helper_suggestion (talk_id, id);

/* What the helper cost, for the monthly limit. It stays when a conversation is deleted. */
CREATE TABLE platform.helper_cost (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    user_id uuid NOT NULL REFERENCES platform.app_user,
    dollars numeric(12, 6) NOT NULL CHECK (dollars >= 0),
    at timestamptz NOT NULL DEFAULT now()
);
CALL platform.protect_company_table('platform.helper_cost');
CREATE INDEX ON platform.helper_cost (company_id, at);
