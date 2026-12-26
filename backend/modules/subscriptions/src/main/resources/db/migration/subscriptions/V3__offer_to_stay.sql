-- A coupon that customers see next to the button that cancels. Each subscription gets it once.
ALTER TABLE subscriptions.settings ADD COLUMN stay_coupon_id uuid, ADD COLUMN stay_text text,
    ADD FOREIGN KEY (company_id, stay_coupon_id) REFERENCES subscriptions.coupon (company_id, id);
ALTER TABLE subscriptions.subscription ADD COLUMN stayed_on date;
