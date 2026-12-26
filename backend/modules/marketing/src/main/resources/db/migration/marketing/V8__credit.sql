-- Which campaign gets the credit when a customer used several before buying.
ALTER TABLE marketing.settings
    ADD COLUMN credit      text    NOT NULL DEFAULT 'LAST' CHECK (credit IN ('LAST', 'FIRST', 'EVEN', 'NEWER')),
    ADD COLUMN credit_days integer NOT NULL DEFAULT 30 CHECK (credit_days BETWEEN 1 AND 365);
