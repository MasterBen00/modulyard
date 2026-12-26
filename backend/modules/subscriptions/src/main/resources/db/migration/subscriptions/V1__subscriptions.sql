CALL platform.open_module_schema('subscriptions');

CREATE TABLE subscriptions.settings (
    id                 uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id         uuid      NOT NULL UNIQUE REFERENCES platform.company,
    tax_included       boolean   NOT NULL DEFAULT false,
    notice_days        integer   NOT NULL DEFAULT 7 CHECK (notice_days BETWEEN 0 AND 60),
    retry_days         integer[] NOT NULL DEFAULT '{3,7,12}',
    end_days           integer   NOT NULL DEFAULT 14 CHECK (end_days BETWEEN 1 AND 365),
    when_unpaid        text      NOT NULL DEFAULT 'PAUSE' CHECK (when_unpaid IN ('PAUSE', 'END', 'NOTHING')),
    payment_account_id uuid,
    customer_change    boolean   NOT NULL DEFAULT true,
    customer_pause     boolean   NOT NULL DEFAULT true,
    email_note         text,
    FOREIGN KEY (company_id, payment_account_id) REFERENCES accounting.account (company_id, id)
);

CREATE TABLE subscriptions.plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    kind       text    NOT NULL DEFAULT 'PLAN' CHECK (kind IN ('PLAN', 'ADD_ON')),
    every      integer NOT NULL DEFAULT 1 CHECK (every BETWEEN 1 AND 365),
    unit       text    NOT NULL DEFAULT 'MONTH' CHECK (unit IN ('DAY', 'WEEK', 'MONTH', 'YEAR')),
    trial_days integer NOT NULL DEFAULT 0 CHECK (trial_days BETWEEN 0 AND 365),
    item_id    uuid,
    online     boolean NOT NULL DEFAULT false,
    about      text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- What a plan costs. A new price is a new row, so customers keep the one they have.
CREATE TABLE subscriptions.price (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    plan_id    uuid    NOT NULL,
    number     integer NOT NULL CHECK (number >= 1),
    kind       text    NOT NULL CHECK (kind IN ('FIXED', 'PERSON', 'USAGE')),
    base_price numeric NOT NULL DEFAULT 0 CHECK (base_price >= 0),
    unit_price numeric NOT NULL DEFAULT 0 CHECK (unit_price >= 0),
    unit       text,
    included   numeric NOT NULL DEFAULT 0 CHECK (included >= 0),
    stepping   text    NOT NULL DEFAULT 'NONE' CHECK (stepping IN ('NONE', 'VOLUME', 'GRADUATED')),
    setup_fee  numeric NOT NULL DEFAULT 0 CHECK (setup_fee >= 0),
    starts_on  date    NOT NULL,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, plan_id, number),
    CHECK (kind <> 'USAGE' OR unit IS NOT NULL),
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id)
);
CREATE TABLE subscriptions.price_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    up_to      numeric CHECK (up_to > 0),
    price      numeric NOT NULL CHECK (price >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.price (company_id, id) ON DELETE CASCADE
);
CREATE TABLE subscriptions.coupon (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    code       text    NOT NULL CHECK (btrim(code) <> ''),
    percent    numeric CHECK (percent > 0 AND percent <= 100),
    amount     numeric CHECK (amount > 0),
    periods    integer CHECK (periods >= 1),
    plan_id    uuid,
    last_day   date,
    most_uses  integer CHECK (most_uses >= 1),
    used       integer NOT NULL DEFAULT 0 CHECK (used >= 0),
    note       text,
    UNIQUE (company_id, id),
    CHECK (num_nonnulls(percent, amount) = 1),
    CONSTRAINT never_used_too_often CHECK (used <= most_uses),
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id)
);
CREATE UNIQUE INDEX coupon_code ON subscriptions.coupon (company_id, lower(code));

CREATE TABLE subscriptions.subscription (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    number        text    NOT NULL,
    contact_id    uuid    NOT NULL,
    plan_id       uuid    NOT NULL,
    price_id      uuid    NOT NULL,
    people        integer NOT NULL DEFAULT 1 CHECK (people BETWEEN 1 AND 1000000),
    state         text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PLANNED', 'TRIAL', 'ACTIVE', 'PAUSED', 'ENDED')),
    starts_on     date    NOT NULL,
    trial_days    integer CHECK (trial_days BETWEEN 0 AND 365),
    coupon_id     uuid,
    -- Periods that still get the coupon. Empty for always.
    coupon_left   integer CHECK (coupon_left >= 0),
    tax_included  boolean NOT NULL DEFAULT false,
    pay_ref       text,
    test          boolean NOT NULL DEFAULT false,
    clock_on      date,
    branch_id     uuid,
    note          text,
    -- Every period is counted from this day, so a 31st comes back after a short month. A new round starts after a pause,
    -- and when the length of the periods changes.
    anchor        date,
    periods       integer NOT NULL DEFAULT 0,
    round         integer NOT NULL DEFAULT 0,
    since         date,
    period_start  date,
    period_end    date,
    next_on       date,
    at_end        text    NOT NULL DEFAULT 'RENEW' CHECK (at_end IN ('RENEW', 'PAUSE', 'END')),
    resume_on     date,
    next_price_id uuid,
    -- What it brings in a month, before tax. Changes are kept in movement.
    monthly       numeric NOT NULL DEFAULT 0 CHECK (monthly >= 0),
    unpaid        boolean NOT NULL DEFAULT false,
    ended_on      date,
    end_reason    text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (test = (clock_on IS NOT NULL)),
    CHECK (state NOT IN ('TRIAL', 'ACTIVE') OR (next_on IS NOT NULL AND period_start <= period_end)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id),
    FOREIGN KEY (company_id, price_id) REFERENCES subscriptions.price (company_id, id),
    FOREIGN KEY (company_id, next_price_id) REFERENCES subscriptions.price (company_id, id),
    FOREIGN KEY (company_id, coupon_id) REFERENCES subscriptions.coupon (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE subscriptions.subscription_add_on (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    plan_id    uuid    NOT NULL,
    quantity   integer NOT NULL DEFAULT 1 CHECK (quantity BETWEEN 1 AND 1000000),
    price_id   uuid    NOT NULL,
    since      date,
    next_price_id uuid,
    UNIQUE (company_id, parent_id, plan_id),
    FOREIGN KEY (company_id, next_price_id) REFERENCES subscriptions.price (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.subscription (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id),
    FOREIGN KEY (company_id, price_id) REFERENCES subscriptions.price (company_id, id)
);

-- What was billed. invoice_id is an invoice, or a credit note when the total is below zero. It is empty when there was
-- nothing to pay, and always empty for a test subscription.
CREATE TABLE subscriptions.bill (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    subscription_id uuid        NOT NULL,
    kind            text        NOT NULL CHECK (kind IN ('PERIOD', 'CHANGE', 'STOP')),
    round           integer     NOT NULL,
    starts_on       date        NOT NULL,
    ends_on         date        NOT NULL,
    made_on         date        NOT NULL,
    invoice_id      uuid,
    net             numeric     NOT NULL,
    tax             numeric     NOT NULL,
    rounding        numeric     NOT NULL,
    total           numeric     NOT NULL,
    discounted      boolean     NOT NULL,
    made_at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, invoice_id),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
-- The promise of this module: one period is billed once, whatever runs twice.
CREATE UNIQUE INDEX one_bill_for_each_period ON subscriptions.bill (company_id, subscription_id, round, starts_on) WHERE kind = 'PERIOD';
CREATE UNIQUE INDEX one_stop_for_each_round ON subscriptions.bill (company_id, subscription_id, round) WHERE kind = 'STOP';
-- Amounts have the sign they have for the customer: a credit is below zero. The days say which time was paid for,
-- so what is left of it on any day can be worked out.
CREATE TABLE subscriptions.bill_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    bill_id     uuid    NOT NULL,
    position    integer NOT NULL,
    kind        text    NOT NULL CHECK (kind IN ('TIME', 'COUPON', 'CREDIT', 'USAGE', 'SETUP')),
    plan_id     uuid    NOT NULL,
    price_id    uuid    NOT NULL,
    starts_on   date    NOT NULL,
    ends_on     date    NOT NULL,
    description text    NOT NULL,
    quantity    numeric NOT NULL,
    price       numeric NOT NULL,
    discount    numeric,
    amount      numeric NOT NULL,
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, bill_id) REFERENCES subscriptions.bill (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id),
    FOREIGN KEY (company_id, price_id) REFERENCES subscriptions.price (company_id, id)
);
-- event_id is chosen by the sender. The unique key makes a repeated event count once.
CREATE TABLE subscriptions.usage_event (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    subscription_id uuid        NOT NULL,
    event_id        text        NOT NULL CHECK (btrim(event_id) <> ''),
    unit            text        NOT NULL,
    quantity        numeric     NOT NULL CHECK (quantity > 0),
    at              timestamptz NOT NULL,
    received_at     timestamptz NOT NULL DEFAULT now(),
    bill_id         uuid,
    CONSTRAINT counted_once UNIQUE (company_id, event_id),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES subscriptions.bill (company_id, id)
);
-- Every change of the monthly income. Adding up amount gives the income on any day.
CREATE TABLE subscriptions.movement (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    subscription_id uuid        NOT NULL,
    date            date        NOT NULL,
    kind            text        NOT NULL CHECK (kind IN ('NEW', 'GROWTH', 'REDUCTION', 'LOST', 'RETURNED')),
    amount          numeric     NOT NULL,
    made_at         timestamptz NOT NULL DEFAULT now(),
    CHECK (CASE WHEN kind IN ('REDUCTION', 'LOST') THEN amount < 0 ELSE amount > 0 END),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
-- Each try to get an unpaid invoice paid: step 0 is right after the invoice, then one for each day in the settings.
CREATE TABLE subscriptions.attempt (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    subscription_id uuid        NOT NULL,
    invoice_id      uuid        NOT NULL,
    step            integer     NOT NULL CHECK (step >= 0),
    kind            text        NOT NULL CHECK (kind IN ('CHARGE', 'REMINDER')),
    state           text        NOT NULL CHECK (state IN ('ASKED', 'PAID', 'REFUSED', 'SENT')),
    amount          numeric     NOT NULL,
    made_on         date        NOT NULL,
    error           text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, invoice_id, step),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
-- One notice for each renewal, even when the job runs twice.
CREATE TABLE subscriptions.notice (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid NOT NULL REFERENCES platform.company,
    subscription_id uuid NOT NULL,
    renews_on       date NOT NULL,
    UNIQUE (company_id, subscription_id, renews_on),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
-- The customer's private page. Every email has an address of its own, so an older email keeps working.
CREATE TABLE subscriptions.link (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    subscription_id uuid        NOT NULL,
    token_hash      bytea       NOT NULL UNIQUE,
    ends_at         timestamptz NOT NULL,
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['plan', 'price', 'coupon', 'subscription'] LOOP
        CALL platform.make_record_table(('subscriptions.' || name)::regclass);
    END LOOP;
    FOR name IN SELECT tablename FROM pg_tables WHERE schemaname = 'subscriptions' AND tablename <> 'flyway_schema_history' LOOP
        CALL platform.protect_company_table(('subscriptions.' || name)::regclass);
    END LOOP;
END $$;
CREATE INDEX ON subscriptions.price_step (company_id, parent_id);
CREATE INDEX ON subscriptions.subscription (company_id, contact_id);
CREATE INDEX ON subscriptions.subscription (company_id, price_id);
CREATE INDEX ON subscriptions.subscription (company_id, plan_id);
CREATE INDEX ON subscriptions.subscription (company_id, starts_on DESC, id DESC);
CREATE INDEX ON subscriptions.subscription (company_id, next_on) WHERE next_on IS NOT NULL;
CREATE INDEX ON subscriptions.subscription_add_on (company_id, price_id);
CREATE INDEX ON subscriptions.bill (company_id, subscription_id, id DESC);
CREATE INDEX ON subscriptions.bill_line (company_id, bill_id);
CREATE INDEX ON subscriptions.usage_event (company_id, subscription_id, unit, at) WHERE bill_id IS NULL;
CREATE INDEX ON subscriptions.usage_event (company_id, subscription_id, id DESC);
CREATE INDEX ON subscriptions.movement (company_id, date);
CREATE INDEX ON subscriptions.movement (company_id, subscription_id);
CREATE INDEX ON subscriptions.attempt (company_id, subscription_id);
CREATE INDEX ON subscriptions.link (company_id, subscription_id);
CREATE INDEX ON subscriptions.plan USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON subscriptions.price USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON subscriptions.coupon USING gin (code platform.gin_trgm_ops);
CREATE INDEX ON subscriptions.subscription USING gin (number platform.gin_trgm_ops);
