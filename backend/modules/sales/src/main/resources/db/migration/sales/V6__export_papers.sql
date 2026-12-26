-- Papers that travel with goods to another country. They are not invoices of the accounts.
CREATE TABLE sales.export_invoice (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    order_id    uuid,
    contact_id  uuid    NOT NULL,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'DONE')),
    date        date    NOT NULL,
    address     text,
    country     text    NOT NULL,
    terms       text    NOT NULL CHECK (terms IN ('EXW', 'FCA', 'CPT', 'CIP', 'DAP', 'DPU', 'DDP', 'FAS', 'FOB', 'CFR', 'CIF')),
    terms_place text    NOT NULL,
    transport   text    NOT NULL CHECK (transport IN ('SEA', 'AIR', 'ROAD', 'RAIL', 'POST')),
    leaves_from text,
    arrives_at  text,
    credit_letter text,
    freight     numeric NOT NULL DEFAULT 0 CHECK (freight >= 0),
    insurance   numeric NOT NULL DEFAULT 0 CHECK (insurance >= 0),
    goods       numeric NOT NULL DEFAULT 0,
    total       numeric NOT NULL DEFAULT 0,
    declaration text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('sales.export_invoice');
CALL platform.protect_company_table('sales.export_invoice');
CREATE INDEX ON sales.export_invoice (company_id, order_id);
CREATE TABLE sales.export_invoice_line (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    description text    NOT NULL,
    customs_code text,
    origin      text,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    price       numeric NOT NULL CHECK (price >= 0),
    amount      numeric NOT NULL DEFAULT 0,
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.export_invoice (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('sales.export_invoice_line');
CREATE TABLE sales.packing_list (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    number     text    NOT NULL,
    order_id   uuid,
    contact_id uuid    NOT NULL,
    state      text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'DONE')),
    date       date    NOT NULL,
    address    text,
    marks      text,
    pieces     integer NOT NULL DEFAULT 0,
    net        numeric NOT NULL DEFAULT 0,
    gross      numeric NOT NULL DEFAULT 0,
    volume     numeric NOT NULL DEFAULT 0,
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('sales.packing_list');
CALL platform.protect_company_table('sales.packing_list');
CREATE INDEX ON sales.packing_list (company_id, order_id);
CREATE TABLE sales.packing_list_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    pieces     integer NOT NULL CHECK (pieces > 0),
    kind       text    NOT NULL CHECK (kind IN ('BOX', 'CRATE', 'PALLET', 'BAG', 'ROLL', 'DRUM', 'OTHER')),
    contents   text    NOT NULL,
    net        numeric NOT NULL CHECK (net >= 0),
    gross      numeric NOT NULL CHECK (gross >= net),
    length     numeric CHECK (length > 0),
    width      numeric CHECK (width > 0),
    height     numeric CHECK (height > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES sales.packing_list (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('sales.packing_list_line');
