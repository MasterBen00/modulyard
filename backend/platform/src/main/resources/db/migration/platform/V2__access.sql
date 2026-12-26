-- The backend sets these two values at the start of every transaction.
-- With no company set, company tables show no rows at all.
CREATE FUNCTION platform.current_company() RETURNS uuid LANGUAGE sql STABLE PARALLEL SAFE
    AS $$ SELECT nullif(current_setting('modulyard.company_id', true), '')::uuid $$;
CREATE FUNCTION platform.acting_user() RETURNS uuid LANGUAGE sql STABLE PARALLEL SAFE
    AS $$ SELECT nullif(current_setting('modulyard.user_id', true), '')::uuid $$;

-- Every company table calls this. Tests fail for any table that forgets.
CREATE PROCEDURE platform.protect_company_table(target regclass) LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', target);
    EXECUTE format('CREATE POLICY company_rows ON %s
        USING (company_id = (SELECT platform.current_company()))
        WITH CHECK (company_id = (SELECT platform.current_company()))', target);
END $$;

ALTER TABLE platform.company
    ADD COLUMN time_zone            text     NOT NULL DEFAULT 'Asia/Dhaka',
    ADD COLUMN number_format        text     NOT NULL DEFAULT 'standard' CHECK (number_format IN ('standard', 'south_asian')),
    ADD COLUMN date_format          text     NOT NULL DEFAULT 'd MMM yyyy' CHECK (date_format IN ('d MMM yyyy', 'dd/MM/yyyy', 'MM/dd/yyyy', 'yyyy-MM-dd')),
    ADD COLUMN financial_year_month smallint NOT NULL DEFAULT 7 CHECK (financial_year_month BETWEEN 1 AND 12),
    ADD COLUMN brand_color          text     NOT NULL DEFAULT '#1f6f54' CHECK (brand_color ~ '^#[0-9a-f]{6}$'),
    ADD COLUMN version              integer  NOT NULL DEFAULT 1;

-- Accounts belong to a person, not a company, so these four tables have no company_id.
CREATE TABLE platform.app_user (
    id                 uuid PRIMARY KEY DEFAULT uuidv7(),
    email              text        NOT NULL CHECK (email = lower(btrim(email)) AND email LIKE '%_@_%'),
    name               text        NOT NULL CHECK (btrim(name) <> ''),
    password_hash      text        NOT NULL,
    email_confirmed_at timestamptz,
    two_step_secret    bytea,
    two_step_on_at     timestamptz,
    two_step_last_used bigint      NOT NULL DEFAULT 0,
    failed_sign_ins    integer     NOT NULL DEFAULT 0,
    locked_until       timestamptz,
    created_at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (email)
);

CREATE TABLE platform.user_session (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    user_id        uuid        NOT NULL REFERENCES platform.app_user ON DELETE CASCADE,
    token_hash     bytea       NOT NULL UNIQUE,
    company_id     uuid        REFERENCES platform.company ON DELETE SET NULL,
    needs_two_step boolean     NOT NULL DEFAULT false,
    device         text        NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    last_seen_at   timestamptz NOT NULL DEFAULT now(),
    expires_at     timestamptz NOT NULL
);
CREATE INDEX ON platform.user_session (user_id);

CREATE TABLE platform.recovery_code (
    user_id   uuid  NOT NULL REFERENCES platform.app_user ON DELETE CASCADE,
    code_hash bytea NOT NULL,
    PRIMARY KEY (user_id, code_hash)
);

CREATE TABLE platform.one_time_token (
    token_hash bytea PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES platform.app_user ON DELETE CASCADE,
    purpose    text        NOT NULL CHECK (purpose IN ('confirm_email', 'reset_password')),
    expires_at timestamptz NOT NULL
);

CREATE TABLE platform.branch (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id),
    UNIQUE (company_id, name)
);
CREATE TABLE platform.department (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id),
    UNIQUE (company_id, name)
);

CREATE TABLE platform.role (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    owner      boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name)
);
CREATE UNIQUE INDEX role_one_owner ON platform.role (company_id) WHERE owner;

CREATE TABLE platform.role_permission (
    company_id uuid NOT NULL,
    role_id    uuid NOT NULL,
    permission text NOT NULL,
    scope      text NOT NULL CHECK (scope IN ('OWN', 'TEAM', 'BRANCH', 'ALL')),
    PRIMARY KEY (role_id, permission),
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id) ON DELETE CASCADE
);

-- Keys that include company_id stop a row from pointing into another company.
CREATE TABLE platform.membership (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    user_id       uuid        NOT NULL REFERENCES platform.app_user,
    active        boolean     NOT NULL DEFAULT true,
    branch_id     uuid,
    department_id uuid,
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, user_id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, department_id) REFERENCES platform.department (company_id, id)
);
CREATE INDEX ON platform.membership (user_id);

CREATE TABLE platform.membership_role (
    company_id    uuid NOT NULL,
    membership_id uuid NOT NULL,
    role_id       uuid NOT NULL,
    PRIMARY KEY (membership_id, role_id),
    FOREIGN KEY (company_id, membership_id) REFERENCES platform.membership (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id)
);

CREATE TABLE platform.invitation (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    email       text        NOT NULL,
    role_id     uuid        NOT NULL,
    token_hash  bytea       NOT NULL UNIQUE,
    invited_by  uuid        NOT NULL REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL,
    UNIQUE (company_id, email),
    FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id) ON DELETE CASCADE
);

CREATE TABLE platform.record_history (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    record_id   uuid        NOT NULL,
    action      text        NOT NULL,
    changes     jsonb       NOT NULL DEFAULT '{}',
    user_id     uuid        REFERENCES platform.app_user,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON platform.record_history (company_id, record_type, record_id, id DESC);
-- Nobody can edit history through the app, including administrators.
REVOKE UPDATE, DELETE ON platform.record_history FROM modulyard_app;

-- Work done after the request. The worker looks across companies, then does
-- each job as the company that asked for it.
CREATE TABLE platform.job (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        REFERENCES platform.company,
    user_id     uuid        REFERENCES platform.app_user,
    kind        text        NOT NULL,
    payload     jsonb       NOT NULL,
    status      text        NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'running', 'done', 'failed')),
    attempts    integer     NOT NULL DEFAULT 0,
    run_at      timestamptz NOT NULL DEFAULT now(),
    error       text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz
);
CREATE INDEX job_queue ON platform.job (run_at) WHERE status IN ('waiting', 'running');

CALL platform.protect_company_table('platform.branch');
CALL platform.protect_company_table('platform.department');
CALL platform.protect_company_table('platform.role');
CALL platform.protect_company_table('platform.role_permission');
CALL platform.protect_company_table('platform.membership_role');
CALL platform.protect_company_table('platform.invitation');
CALL platform.protect_company_table('platform.record_history');

-- People also see their own memberships, so they can switch company.
ALTER TABLE platform.membership ENABLE ROW LEVEL SECURITY;
CREATE POLICY company_rows ON platform.membership
    USING (company_id = (SELECT platform.current_company()) OR user_id = (SELECT platform.acting_user()))
    WITH CHECK (company_id = (SELECT platform.current_company()));

ALTER TABLE platform.company ENABLE ROW LEVEL SECURITY;
CREATE POLICY company_rows ON platform.company
    USING (id = (SELECT platform.current_company())
           OR EXISTS (SELECT 1 FROM platform.membership m
                       WHERE m.company_id = company.id AND m.active
                         AND m.user_id = (SELECT platform.acting_user())))
    WITH CHECK (id = (SELECT platform.current_company()));

ALTER TABLE platform.job ENABLE ROW LEVEL SECURITY;
CREATE POLICY company_rows ON platform.job
    USING (company_id IS NOT DISTINCT FROM (SELECT platform.current_company())
           OR current_setting('modulyard.worker', true) = 'on')
    WITH CHECK (company_id IS NOT DISTINCT FROM (SELECT platform.current_company())
           OR current_setting('modulyard.worker', true) = 'on');
