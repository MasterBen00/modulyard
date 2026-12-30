-- When the price of a pass counts as income: on the day of the invoice, day by day, or with each visit.
ALTER TABLE bookings.pass_type ADD COLUMN income text NOT NULL DEFAULT 'INVOICE' CHECK (income IN ('INVOICE', 'DAYS', 'VISITS'));
-- Copied when the pass is sold. set_aside is the price without tax that waits, earned is what of it has counted already.
ALTER TABLE bookings.pass ADD COLUMN income text NOT NULL DEFAULT 'INVOICE' CHECK (income IN ('INVOICE', 'DAYS', 'VISITS')),
    ADD COLUMN set_aside numeric, ADD COLUMN earned numeric, ADD COLUMN income_account_id uuid, ADD COLUMN counted_on date,
    ADD FOREIGN KEY (company_id, income_account_id) REFERENCES accounting.account (company_id, id);
CREATE INDEX ON bookings.pass (company_id) WHERE set_aside <> earned;
