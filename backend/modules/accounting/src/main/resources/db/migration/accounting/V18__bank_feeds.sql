-- Bank accounts whose lines come in by themselves through a connected bank service.
CREATE TABLE accounting.bank_feed (
    company_id uuid        NOT NULL REFERENCES platform.company,
    account_id uuid        NOT NULL,
    outside_id text        NOT NULL,
    name       text        NOT NULL,
    since      date        NOT NULL,
    asked_at   timestamptz,
    heard_at   timestamptz,
    read_to    date,
    added      integer     NOT NULL DEFAULT 0,
    error      text,
    PRIMARY KEY (company_id, account_id),
    UNIQUE (company_id, outside_id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);
CALL platform.protect_company_table('accounting.bank_feed');
