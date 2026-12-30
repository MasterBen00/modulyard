-- The project that does the work of an order. Projects is a module of its own, which an app may not have, so there is no key to it here.
CREATE TABLE sales.order_project (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    order_id       uuid NOT NULL,
    project_id     uuid NOT NULL,
    cost_centre_id uuid NOT NULL,
    UNIQUE (company_id, order_id),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('sales.order_project');
