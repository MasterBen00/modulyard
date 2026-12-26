-- The supplier sends the goods straight to the customer of the sales order this is bought for.
ALTER TABLE purchasing.purchase_order ADD COLUMN straight boolean NOT NULL DEFAULT false, ADD COLUMN ship_to text;
