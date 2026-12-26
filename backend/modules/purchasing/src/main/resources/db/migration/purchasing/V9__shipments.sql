-- Goods bought abroad on their way: papers, letter of credit, customs and the costs of bringing them in.
CREATE TABLE purchasing.shipment (
    id                 uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id         uuid NOT NULL REFERENCES platform.company,
    number             text NOT NULL,
    state              text NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'SHIPPED', 'ARRIVED', 'CLEARED', 'DONE', 'CANCELLED')),
    way                text NOT NULL CHECK (way IN ('SEA', 'AIR', 'ROAD', 'RAIL', 'POST')),
    carrier_id         uuid,
    vessel             text,
    transport_number   text,
    containers         text[] NOT NULL DEFAULT '{}',
    from_place         text,
    to_place           text,
    shipped_on         date,
    expected_on        date,
    arrived_on         date,
    free_until         date,
    broker_id          uuid,
    declaration_number text,
    cleared_on         date,
    credit_number      text,
    credit_bank        text,
    credit_amount      numeric CHECK (credit_amount > 0),
    credit_currency    text,
    ship_by            date,
    papers_days        integer CHECK (papers_days BETWEEN 1 AND 365),
    credit_ends_on     date,
    goods_value        numeric NOT NULL DEFAULT 0,
    total              numeric NOT NULL DEFAULT 0,
    share              numeric,
    cost_document_id   text,
    note               text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    FOREIGN KEY (company_id, carrier_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, broker_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('purchasing.shipment');
CALL platform.protect_company_table('purchasing.shipment');

CREATE TABLE purchasing.shipment_order (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    order_id   uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.shipment (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, order_id) REFERENCES purchasing.purchase_order (company_id, id)
);
CREATE INDEX ON purchasing.shipment_order (company_id, parent_id);
CREATE INDEX ON purchasing.shipment_order (company_id, order_id);
CREATE TABLE purchasing.shipment_paper (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    name         text    NOT NULL,
    paper_number text,
    got_on       date,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.shipment (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON purchasing.shipment_paper (company_id, parent_id);
CREATE TABLE purchasing.shipment_cost (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('FREIGHT', 'INSURANCE', 'DUTY', 'CLEARING', 'PORT', 'INLAND', 'BANK', 'OTHER')),
    text       text,
    planned    numeric,
    amount     numeric,
    FOREIGN KEY (company_id, parent_id) REFERENCES purchasing.shipment (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON purchasing.shipment_cost (company_id, parent_id);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['shipment_order', 'shipment_paper', 'shipment_cost'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'purchasing.' || name);
    END LOOP;
END $$;
