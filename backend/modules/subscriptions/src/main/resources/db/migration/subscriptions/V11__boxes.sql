-- Goods that are sent again and again: what is in a box, how often it goes, and what went out.
ALTER TABLE subscriptions.plan
    ADD COLUMN box_every integer CHECK (box_every BETWEEN 1 AND 365),
    ADD COLUMN box_unit  text CHECK (box_unit IN ('DAY', 'WEEK', 'MONTH')),
    ADD COLUMN box_lead  integer NOT NULL DEFAULT 0 CHECK (box_lead BETWEEN 0 AND 30);
ALTER TABLE subscriptions.subscription
    ADD COLUMN send_to     text,
    -- The days follow from this one, like the periods do from theirs.
    ADD COLUMN box_anchor  date,
    ADD COLUMN next_box_on date;
CREATE TABLE subscriptions.plan_goods (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.plan (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('subscriptions.plan_goods');
CREATE TABLE subscriptions.own_goods (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.subscription (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('subscriptions.own_goods');
CREATE TABLE subscriptions.box (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    subscription_id uuid    NOT NULL,
    number          integer NOT NULL,
    due_on          date    NOT NULL,
    contents        text    NOT NULL,
    state           text    NOT NULL DEFAULT 'READY' CHECK (state IN ('READY', 'SENT', 'CANCELLED')),
    -- The delivery of the stock module, or null where somebody ticks off the box by hand.
    document_type   text,
    document_id     uuid,
    sent_on         date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, subscription_id, number),
    CHECK ((document_type IS NULL) = (document_id IS NULL)),
    FOREIGN KEY (company_id, subscription_id) REFERENCES subscriptions.subscription (company_id, id)
);
CREATE INDEX ON subscriptions.box (company_id, document_id);
CREATE INDEX ON subscriptions.subscription (company_id, next_box_on);
CALL platform.protect_company_table('subscriptions.box');
