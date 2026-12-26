-- An agreement for a longer time: how long, how it goes on, how much is used at least, and how the price grows each year.
CREATE TABLE subscriptions.term (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    number          text    NOT NULL,
    subscription_id uuid    NOT NULL,
    starts_on       date    NOT NULL,
    ends_on         date    NOT NULL,
    renew_months    integer NOT NULL DEFAULT 0 CHECK (renew_months BETWEEN 0 AND 120),
    notice_days     integer NOT NULL DEFAULT 0 CHECK (notice_days BETWEEN 0 AND 730),
    least_usage     numeric CHECK (least_usage > 0),
    increase        numeric CHECK (increase > 0 AND increase <= 100),
    state           text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ACTIVE', 'ENDED')),
    -- The day it ends for good, once somebody gave notice.
    leaves_on       date,
    note            text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
CALL platform.make_record_table('subscriptions.term');
CALL platform.protect_company_table('subscriptions.term');
CREATE UNIQUE INDEX one_term_at_a_time ON subscriptions.term (company_id, subscription_id) WHERE state = 'ACTIVE';
ALTER TABLE subscriptions.bill_line DROP CONSTRAINT bill_line_kind_check;
ALTER TABLE subscriptions.bill_line ADD CONSTRAINT bill_line_kind_check CHECK (kind IN ('TIME', 'COUPON', 'CREDIT', 'USAGE', 'SETUP', 'PREPAID', 'LEAST'));
