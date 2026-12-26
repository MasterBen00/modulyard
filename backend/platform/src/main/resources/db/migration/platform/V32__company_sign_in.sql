-- Signing in through the company's own service (OpenID Connect), and people kept in step with its directory (SCIM 2.0).
ALTER TABLE platform.company ADD COLUMN sso_only boolean NOT NULL DEFAULT false;
-- Whoever came through one company's service may be only in that company: its service could say it is anybody.
ALTER TABLE platform.user_session ADD COLUMN only_company uuid REFERENCES platform.company ON DELETE CASCADE;

CREATE TABLE platform.sso (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL UNIQUE REFERENCES platform.company,
    active         boolean NOT NULL DEFAULT false,
    issuer         text,
    client_id      text,
    sealed         bytea,
    domains        text[]  NOT NULL DEFAULT '{}',
    role_id        uuid,
    directory_hash bytea UNIQUE,
    directory_at   timestamptz,
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id) ON DELETE SET NULL (role_id),
    CHECK (NOT active OR issuer IS NOT NULL AND client_id IS NOT NULL AND sealed IS NOT NULL)
);
CALL platform.protect_company_table('platform.sso');

-- Who a person is for the company's service. The email can change hands there, the subject cannot.
CREATE TABLE platform.sso_person (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    user_id     uuid    NOT NULL REFERENCES platform.app_user,
    subject     text,
    external_id text,
    made_here   boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, user_id),
    UNIQUE (company_id, subject)
);
CALL platform.protect_company_table('platform.sso_person');

CREATE TABLE platform.sso_try (
    state_hash bytea PRIMARY KEY,
    company_id uuid        NOT NULL REFERENCES platform.company,
    nonce      text        NOT NULL,
    verifier   text        NOT NULL,
    next       text        NOT NULL,
    expires_at timestamptz NOT NULL
);
CALL platform.protect_company_table('platform.sso_try');
