-- Something that is sold before it exists. Orders are promised for this day.
ALTER TABLE catalogue.item ADD COLUMN comes_on date;
ALTER TABLE catalogue.item ADD COLUMN preorder_most numeric CHECK (preorder_most > 0);
