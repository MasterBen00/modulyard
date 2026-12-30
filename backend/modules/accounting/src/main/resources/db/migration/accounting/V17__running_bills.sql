-- A bill that grows while something goes on, such as a stay in a hotel or a year at a school. Any module can keep one for its records.
CREATE TABLE accounting.running_bill (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    record_type text NOT NULL,
    record_id   uuid NOT NULL,
    contact_id  uuid NOT NULL,
    reference   text NOT NULL,
    branch_id   uuid,
    UNIQUE (company_id, id),
    UNIQUE (company_id, record_type, record_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id)
);
CREATE TABLE accounting.running_charge (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    bill_id      uuid    NOT NULL,
    -- What it is for, so nothing is charged twice when the same work runs again.
    charge_key   text    NOT NULL,
    text         text    NOT NULL CHECK (btrim(text) <> ''),
    on_date      date    NOT NULL,
    quantity     numeric NOT NULL,
    price        numeric NOT NULL,
    amount       numeric NOT NULL,
    item_id      uuid,
    tax_group_id uuid,
    reason       text,
    undoes_id    uuid,
    invoice_id   uuid,
    made_by      uuid REFERENCES platform.app_user,
    made_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, bill_id, charge_key),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.running_bill (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, undoes_id) REFERENCES accounting.running_charge (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE UNIQUE INDEX ON accounting.running_charge (company_id, undoes_id) WHERE undoes_id IS NOT NULL;
CREATE TABLE accounting.running_payment (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    bill_id    uuid NOT NULL,
    receipt_id uuid NOT NULL,
    request_id uuid,
    UNIQUE (company_id, receipt_id),
    UNIQUE (company_id, bill_id, request_id),
    FOREIGN KEY (company_id, bill_id) REFERENCES accounting.running_bill (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id)
);
CALL platform.protect_company_table('accounting.running_bill');
CALL platform.protect_company_table('accounting.running_charge');
CALL platform.protect_company_table('accounting.running_payment');
REVOKE DELETE ON accounting.running_bill, accounting.running_charge, accounting.running_payment FROM modulyard_app;
CREATE INDEX ON accounting.running_bill (company_id, contact_id);
CREATE INDEX ON accounting.running_charge (company_id, bill_id);
CREATE INDEX ON accounting.running_charge (company_id, invoice_id);
CREATE INDEX ON accounting.running_payment (company_id, bill_id);
