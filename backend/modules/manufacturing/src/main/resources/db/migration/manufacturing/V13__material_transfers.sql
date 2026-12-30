CREATE TABLE manufacturing.transfer_request (
    company_id uuid NOT NULL REFERENCES platform.company,
    request_id uuid NOT NULL,
    transfer_id uuid NOT NULL,
    warehouse_id uuid NOT NULL,
    item_id uuid NOT NULL,
    from_id uuid NOT NULL,
    quantity numeric NOT NULL CHECK (quantity > 0),
    needed_on date NOT NULL,
    expected_on date NOT NULL,
    PRIMARY KEY (company_id, request_id),
    FOREIGN KEY (company_id, transfer_id) REFERENCES inventory.transfer (company_id, id)
);
CALL platform.protect_company_table('manufacturing.transfer_request');
