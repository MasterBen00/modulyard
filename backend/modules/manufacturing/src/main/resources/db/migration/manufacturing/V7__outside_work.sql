-- Steps that another company does. Materials and pieces go there and come back, and its price is a part of what the product costs.
ALTER TABLE manufacturing.material_step ADD COLUMN supplier_id uuid, ADD COLUMN price numeric CHECK (price >= 0), ADD FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id);
ALTER TABLE manufacturing.work_order ADD COLUMN supplier_id uuid, ADD COLUMN price numeric CHECK (price >= 0), ADD FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id);

ALTER TABLE manufacturing.work_cost DROP CONSTRAINT work_cost_kind_check;
ALTER TABLE manufacturing.work_cost ADD CONSTRAINT work_cost_kind_check CHECK (kind IN ('LABOUR', 'MACHINE', 'OVERHEAD', 'OUTSIDE'));

CREATE TABLE manufacturing.outside (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    number      text    NOT NULL,
    supplier_id uuid    NOT NULL,
    order_id    uuid    NOT NULL,
    work_id     uuid    NOT NULL,
    item_id     uuid    NOT NULL,
    work        text    NOT NULL,
    quantity    numeric NOT NULL CHECK (quantity > 0),
    good        numeric NOT NULL DEFAULT 0 CHECK (good >= 0),
    lost        numeric NOT NULL DEFAULT 0 CHECK (lost >= 0),
    price       numeric NOT NULL CHECK (price >= 0),
    materials   text,
    state       text    NOT NULL CHECK (state IN ('SENT', 'BACK')),
    sent_on     date    NOT NULL,
    due_on      date    NOT NULL CHECK (due_on >= sent_on),
    back_on     date,
    note        text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (good + lost <= quantity),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, work_id) REFERENCES manufacturing.work_order (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON manufacturing.outside (company_id, work_id);
CALL platform.make_record_table('manufacturing.outside');
CALL platform.protect_company_table('manufacturing.outside');

CREATE OR REPLACE VIEW manufacturing.order_cost WITH (security_invoker = true) AS
SELECT o.company_id, o.id AS order_id, m.value - b.value AS materials, w.labour, w.machine, w.overhead, p.value AS finished, s.value AS scrap,
       m.value - b.value + w.labour + w.machine + w.overhead + w.outside - p.value - s.value AS unfinished, w.outside
  FROM manufacturing.production_order o
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.issue i WHERE i.order_id = o.id) m
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.by_product y WHERE y.order_id = o.id) b
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount) FILTER (WHERE kind = 'LABOUR'), 0) AS labour, coalesce(sum(amount) FILTER (WHERE kind = 'MACHINE'), 0) AS machine,
                             coalesce(sum(amount) FILTER (WHERE kind = 'OVERHEAD'), 0) AS overhead, coalesce(sum(amount) FILTER (WHERE kind = 'OUTSIDE'), 0) AS outside FROM manufacturing.work_cost c WHERE c.order_id = o.id) w
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.output u WHERE u.order_id = o.id) p
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.scrap c WHERE c.order_id = o.id) s;
