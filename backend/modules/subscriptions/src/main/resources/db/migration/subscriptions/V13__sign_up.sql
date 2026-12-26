-- Customers who start a subscription by themselves. It only starts when they open the link in their email.
ALTER TABLE subscriptions.settings ADD COLUMN sign_up boolean NOT NULL DEFAULT false;
CREATE TABLE subscriptions.sign_up (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    plan_id         uuid        NOT NULL,
    -- The price they saw.
    price_id        uuid        NOT NULL,
    people          integer     NOT NULL CHECK (people BETWEEN 1 AND 10000),
    name            text        NOT NULL,
    email           text        NOT NULL,
    token_hash      bytea       NOT NULL UNIQUE,
    asked_at        timestamptz NOT NULL DEFAULT now(),
    ends_at         timestamptz NOT NULL,
    subscription_id uuid,
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id),
    FOREIGN KEY (company_id, price_id) REFERENCES subscriptions.price (company_id, id),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
CREATE INDEX ON subscriptions.sign_up (company_id, lower(email), asked_at);
CALL platform.protect_company_table('subscriptions.sign_up');
