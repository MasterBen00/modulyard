-- A discount code of another module, such as an offer in Sales, that was used at the till.
ALTER TABLE pos.sale ADD COLUMN shared_code text;
