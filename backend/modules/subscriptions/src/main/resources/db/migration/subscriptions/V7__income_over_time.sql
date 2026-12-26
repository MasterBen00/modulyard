-- What customers paid for later months is not income yet. At the end of each month the books show it as owed.
CREATE TABLE subscriptions.income_setting (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    active     boolean NOT NULL DEFAULT false
);
CALL platform.protect_company_table('subscriptions.income_setting');
-- How much of each income account waited at the end of a month. The next month books only the difference.
CREATE TABLE subscriptions.income_wait (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    month_end  date    NOT NULL,
    account_id uuid    NOT NULL,
    amount     numeric NOT NULL,
    entry_id   uuid    NOT NULL,
    UNIQUE (company_id, month_end, account_id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CALL platform.protect_company_table('subscriptions.income_wait');
