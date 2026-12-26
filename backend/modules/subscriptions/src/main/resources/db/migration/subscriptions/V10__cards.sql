-- A card for each member of a subscription, and the doors or desks that ask whether it may come in.
CREATE TABLE subscriptions.card (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid NOT NULL REFERENCES platform.company,
    name            text NOT NULL CHECK (btrim(name) <> ''),
    subscription_id uuid NOT NULL,
    code            text NOT NULL,
    state           text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'BLOCKED')),
    note            text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
CALL platform.make_record_table('subscriptions.card');
CALL platform.protect_company_table('subscriptions.card');
CREATE INDEX ON subscriptions.card (company_id, subscription_id);
CREATE TABLE subscriptions.door (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    from_time  text CHECK (from_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    to_time    text CHECK (to_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' AND to_time > from_time),
    CHECK ((from_time IS NULL) = (to_time IS NULL)),
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('subscriptions.door');
CALL platform.protect_company_table('subscriptions.door');
CREATE TABLE subscriptions.door_plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    plan_id    uuid    NOT NULL,
    most       integer CHECK (most > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.door (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id)
);
CALL platform.protect_company_table('subscriptions.door_plan');
CREATE TABLE subscriptions.visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    card_id    uuid        NOT NULL,
    door_id    uuid        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    -- Why it was sent away, or null when it came in.
    refused    text,
    FOREIGN KEY (company_id, card_id) REFERENCES subscriptions.card (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, door_id) REFERENCES subscriptions.door (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('subscriptions.visit');
CREATE INDEX ON subscriptions.visit (company_id, card_id, at DESC);
CREATE INDEX ON subscriptions.visit (company_id, door_id, at DESC);
