-- Partners who sell our plans themselves at a lower price, or who bring customers and get a part.
CREATE TABLE subscriptions.partner (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    contact_id uuid    NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('RESELLER', 'COMMISSION')),
    percent    numeric NOT NULL CHECK (percent > 0 AND percent < 100),
    months     integer CHECK (months BETWEEN 1 AND 240),
    starts_on  date    NOT NULL,
    ends_on    date,
    note       text,
    CHECK (ends_on >= starts_on),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('subscriptions.partner');
CALL platform.protect_company_table('subscriptions.partner');
CREATE TABLE subscriptions.partner_plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    plan_id    uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.partner (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, plan_id) REFERENCES subscriptions.plan (company_id, id)
);
CALL platform.protect_company_table('subscriptions.partner_plan');
ALTER TABLE subscriptions.subscription ADD COLUMN partner_id uuid, ADD FOREIGN KEY (company_id, partner_id) REFERENCES contacts.contact (company_id, id);
CREATE INDEX ON subscriptions.partner (company_id, contact_id);
CREATE INDEX ON subscriptions.subscription (company_id, partner_id);
