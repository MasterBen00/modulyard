-- Money customers pay on the page of a payment service, what is given back, and what the service then sends to the bank.
ALTER TABLE accounting.settings ADD COLUMN pay_online boolean NOT NULL DEFAULT true, ADD COLUMN payout_account_id uuid,
    ADD FOREIGN KEY (company_id, payout_account_id) REFERENCES accounting.account (company_id, id);

CREATE TABLE accounting.online_payment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    contact_id   uuid    NOT NULL,
    about        text    NOT NULL,
    subject      text    NOT NULL,
    subject_id   uuid    NOT NULL,
    state        text    NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'PENDING', 'PAID', 'REVIEW', 'ENDED')),
    date         date    NOT NULL,
    amount       numeric NOT NULL CHECK (amount > 0),
    paid_on      date,
    receipt_id   uuid,
    refunded     numeric NOT NULL DEFAULT 0 CHECK (refunded >= 0),
    fee          numeric,
    payout_id    uuid,
    problem      text,
    -- How the service calls the page and the payment, and the card it saved.
    page_id      text,
    page_url     text,
    payment_ref  text,
    back         text,
    ends_at      timestamptz,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id)
);
CALL platform.make_record_table('accounting.online_payment');
CALL platform.protect_company_table('accounting.online_payment');
CREATE INDEX ON accounting.online_payment (company_id, subject, subject_id);
CREATE INDEX ON accounting.online_payment (company_id, contact_id);
CREATE INDEX ON accounting.online_payment (company_id, receipt_id);
CREATE UNIQUE INDEX ON accounting.online_payment (company_id, page_id);
CREATE UNIQUE INDEX ON accounting.online_payment (company_id, payment_ref);

CREATE TABLE accounting.online_refund (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    payment_id  uuid    NOT NULL,
    contact_id  uuid    NOT NULL,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ASKED', 'DONE', 'REFUSED')),
    date        date    NOT NULL,
    amount      numeric NOT NULL CHECK (amount > 0),
    reason      text,
    receipt_id  uuid,
    outside_id  text,
    problem     text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, payment_id) REFERENCES accounting.online_payment (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id)
);
CALL platform.make_record_table('accounting.online_refund');
CALL platform.protect_company_table('accounting.online_refund');
CREATE INDEX ON accounting.online_refund (company_id, payment_id);
CREATE INDEX ON accounting.online_refund (company_id, contact_id);

CREATE TABLE accounting.online_payout (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL,
    outside_id text    NOT NULL,
    state      text    NOT NULL DEFAULT 'REVIEW' CHECK (state IN ('REVIEW', 'POSTED', 'RETURNED')),
    arrives    date    NOT NULL,
    amount     numeric NOT NULL,
    taken      numeric NOT NULL DEFAULT 0,
    fees       numeric NOT NULL DEFAULT 0,
    problem    text,
    entry_id   uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    UNIQUE (company_id, outside_id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.make_record_table('accounting.online_payout');
CALL platform.protect_company_table('accounting.online_payout');
ALTER TABLE accounting.online_payment ADD FOREIGN KEY (company_id, payout_id) REFERENCES accounting.online_payout (company_id, id);
CREATE INDEX ON accounting.online_payment (company_id, payout_id);

CREATE TABLE accounting.online_payout_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('PAYMENT', 'REFUND', 'OTHER')),
    payment_id uuid,
    refund_id  uuid,
    outside_id text,
    about      text,
    amount     numeric NOT NULL,
    fee        numeric NOT NULL DEFAULT 0,
    problem    text,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.online_payout (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, payment_id) REFERENCES accounting.online_payment (company_id, id),
    FOREIGN KEY (company_id, refund_id) REFERENCES accounting.online_refund (company_id, id)
);
CREATE INDEX ON accounting.online_payout_line (company_id, parent_id);
CREATE INDEX ON accounting.online_payout_line (company_id, payment_id);
CREATE INDEX ON accounting.online_payout_line (company_id, refund_id);
CALL platform.protect_company_table('accounting.online_payout_line');
