-- The commission of a partner, put into a bill once. Each bill of a customer counts in one payout only.
CREATE TABLE subscriptions.partner_payout (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    partner_id uuid    NOT NULL,
    until      date    NOT NULL,
    account_id uuid    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    bill_id    uuid,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, partner_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.bill (company_id, id)
);
CALL platform.make_record_table('subscriptions.partner_payout');
CALL platform.protect_company_table('subscriptions.partner_payout');
CREATE INDEX ON subscriptions.partner_payout (company_id, partner_id);
CREATE TABLE subscriptions.partner_payout_bill (
    company_id uuid NOT NULL REFERENCES platform.company,
    payout_id  uuid NOT NULL,
    bill_id    uuid NOT NULL,
    PRIMARY KEY (company_id, bill_id),
    FOREIGN KEY (company_id, payout_id) REFERENCES subscriptions.partner_payout (company_id, id),
    FOREIGN KEY (company_id, bill_id) REFERENCES subscriptions.bill (company_id, id)
);
CALL platform.protect_company_table('subscriptions.partner_payout_bill');
CREATE INDEX ON subscriptions.partner_payout_bill (company_id, payout_id);
