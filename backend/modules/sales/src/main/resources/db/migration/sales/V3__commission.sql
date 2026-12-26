-- Who earns what on a sale.
CREATE TABLE sales.commission_rule (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    person_id   uuid REFERENCES platform.app_user,
    team_id     uuid,
    item_id     uuid,
    category_id uuid,
    percent     numeric NOT NULL CHECK (percent >= 0 AND percent <= 100),
    of_what     text    NOT NULL DEFAULT 'SALES' CHECK (of_what IN ('SALES', 'MARGIN')),
    earned_when text    NOT NULL DEFAULT 'PAID' CHECK (earned_when IN ('BILLED', 'PAID')),
    starts_on   date    NOT NULL,
    ends_on     date,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    CHECK (num_nonnulls(person_id, team_id) < 2),
    CHECK (num_nonnulls(item_id, category_id) < 2),
    FOREIGN KEY (company_id, team_id) REFERENCES sales.team (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id)
);
CALL platform.make_record_table('sales.commission_rule');
CALL platform.protect_company_table('sales.commission_rule');

-- What one person earned up to a day, less what earlier statements gave already.
CREATE TABLE sales.commission (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL DEFAULT 'Draft',
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'APPROVED', 'PAID', 'CANCELLED')),
    person_id   uuid    NOT NULL REFERENCES platform.app_user,
    until_on    date    NOT NULL,
    total       numeric NOT NULL DEFAULT 0,
    pay_on      date,
    bank_id     uuid,
    note        text,
    UNIQUE (company_id, id),
    CHECK (state NOT IN ('APPROVED', 'PAID') OR total > 0),
    FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id)
);
CALL platform.make_record_table('sales.commission');
CALL platform.protect_company_table('sales.commission');
CREATE UNIQUE INDEX one_draft_commission ON sales.commission (company_id, person_id) WHERE state = 'DRAFT' AND archived_at IS NULL;
CREATE TABLE sales.commission_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    order_id   uuid    NOT NULL,
    rule_id    uuid    NOT NULL,
    base       numeric NOT NULL,
    percent    numeric NOT NULL,
    earned     numeric NOT NULL,
    before     numeric NOT NULL,
    amount     numeric NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.commission (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, rule_id) REFERENCES sales.commission_rule (company_id, id)
);
CREATE INDEX ON sales.commission_line (company_id, parent_id);
CREATE INDEX ON sales.commission_line (company_id, order_id);
CALL platform.protect_company_table('sales.commission_line');
