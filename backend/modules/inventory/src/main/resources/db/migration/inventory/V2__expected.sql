-- The day an order hopes for. The day it really happened is the document's own date.
ALTER TABLE inventory.receipt ADD COLUMN expected_on date;
ALTER TABLE inventory.delivery ADD COLUMN expected_on date;
