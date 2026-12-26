-- What a purchase is for. The records belong to other modules, which may be missing.
ALTER TABLE purchasing.purchase_order ADD COLUMN project_id uuid, ADD COLUMN asset_id uuid, ADD COLUMN sales_order_id uuid;
ALTER TABLE purchasing.request ADD COLUMN project_id uuid, ADD COLUMN asset_id uuid, ADD COLUMN sales_order_id uuid;
CREATE INDEX ON purchasing.purchase_order (company_id, project_id) WHERE project_id IS NOT NULL;
CREATE INDEX ON purchasing.purchase_order (company_id, asset_id) WHERE asset_id IS NOT NULL;
CREATE INDEX ON purchasing.purchase_order (company_id, sales_order_id) WHERE sales_order_id IS NOT NULL;
