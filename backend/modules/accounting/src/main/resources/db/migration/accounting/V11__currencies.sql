-- Books are kept in the company's own currency. A document, payment or bank account in another one carries its own amounts beside them.
CREATE TABLE accounting.exchange_rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    currency   text    NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    date       date    NOT NULL,
    rate       numeric NOT NULL CHECK (rate > 0), -- what one of it is in the company's own currency
    source     text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, currency, date)
);
CALL platform.make_record_table('accounting.exchange_rate');
CALL platform.protect_company_table('accounting.exchange_rate');

ALTER TABLE accounting.account ADD COLUMN currency text CHECK (currency ~ '^[A-Z]{3}$'), ADD CONSTRAINT only_banks_have_a_currency CHECK (currency IS NULL OR kind = 'BANK');
ALTER TABLE accounting.entry_line ADD COLUMN foreign_amount numeric; -- above zero is a debit
ALTER TABLE accounting.open_item ADD COLUMN currency text, ADD COLUMN foreign_amount numeric CHECK (foreign_amount > 0), ADD COLUMN foreign_balance numeric CHECK (foreign_balance BETWEEN 0 AND foreign_amount),
    ADD CONSTRAINT foreign_is_complete CHECK ((currency IS NULL) = (foreign_amount IS NULL) AND (currency IS NULL) = (foreign_balance IS NULL));
-- In another currency both sides can be worth something else in our money. The difference is a gain or a loss.
ALTER TABLE accounting.settlement ADD COLUMN paid_amount numeric CHECK (paid_amount >= 0), ADD COLUMN foreign_amount numeric CHECK (foreign_amount > 0), ADD COLUMN entry_id uuid,
    ADD FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id), DROP CONSTRAINT settlement_amount_check, ADD CONSTRAINT settlement_amount_check CHECK (amount > 0 OR (foreign_amount IS NOT NULL AND amount = 0));

DO $$
DECLARE doc text; pay text;
BEGIN
    FOREACH doc IN ARRAY ARRAY['invoice', 'bill'] LOOP
        EXECUTE format('ALTER TABLE accounting.%1$I ADD COLUMN currency text CHECK (currency ~ ''^[A-Z]{3}$''), ADD COLUMN rate numeric CHECK (rate > 0), ADD COLUMN foreign_net numeric, ADD COLUMN foreign_tax numeric, ADD COLUMN foreign_total numeric, ADD COLUMN foreign_balance numeric, ADD CONSTRAINT rate_with_currency CHECK ((currency IS NULL) = (rate IS NULL))', doc);
        EXECUTE format('ALTER TABLE accounting.%1$I ADD COLUMN foreign_price numeric, ADD COLUMN foreign_amount numeric, ADD COLUMN foreign_tax numeric', doc || '_line');
    END LOOP;
    FOREACH pay IN ARRAY ARRAY['receipt', 'supplier_payment'] LOOP
        EXECUTE format('ALTER TABLE accounting.%1$I ADD COLUMN currency text CHECK (currency ~ ''^[A-Z]{3}$''), ADD COLUMN rate numeric CHECK (rate > 0), ADD COLUMN foreign_amount numeric CHECK (foreign_amount >= 0), ADD COLUMN foreign_withheld numeric CHECK (foreign_withheld >= 0), ADD COLUMN foreign_unused numeric, ADD CONSTRAINT rate_with_currency CHECK ((currency IS NULL) = (rate IS NULL))', pay);
    END LOOP;
END $$;
ALTER TABLE accounting.transfer ADD COLUMN foreign_amount numeric CHECK (foreign_amount > 0);
ALTER TABLE accounting.cash_entry ADD COLUMN foreign_amount numeric CHECK (foreign_amount > 0);
