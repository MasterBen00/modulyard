-- Customers can pay on the page of a payment service.
ALTER TABLE website.site ADD COLUMN pay_card boolean NOT NULL DEFAULT false;
ALTER TABLE website.store_order ADD COLUMN refunding boolean NOT NULL DEFAULT false;
ALTER TABLE website.store_order DROP CONSTRAINT store_order_pay_check, ADD CONSTRAINT store_order_pay_check CHECK (pay IN ('CASH', 'BANK', 'TEST', 'ACCOUNT', 'CARD'));
