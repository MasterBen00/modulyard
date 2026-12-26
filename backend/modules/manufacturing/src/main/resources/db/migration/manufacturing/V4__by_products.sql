-- What comes out next to the product, such as sawdust or whey. Its value is taken off the cost of the product.
CREATE TABLE manufacturing.list_by_product (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    value      numeric NOT NULL DEFAULT 0 CHECK (value >= 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.material_list (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('manufacturing.list_by_product');
CREATE INDEX ON manufacturing.list_by_product (company_id, parent_id);
CREATE TABLE manufacturing.by_product (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    order_id   uuid        NOT NULL,
    item_id    uuid        NOT NULL,
    quantity   numeric     NOT NULL CHECK (quantity > 0),
    value      numeric     NOT NULL CHECK (value >= 0),
    lots       text[]      NOT NULL DEFAULT '{}',
    date       date        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    user_id    uuid REFERENCES platform.app_user,
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('manufacturing.by_product');
CREATE INDEX ON manufacturing.by_product (company_id, order_id);

-- Materials count without what came back out as something else.
CREATE OR REPLACE VIEW manufacturing.order_cost WITH (security_invoker = true) AS
SELECT o.company_id, o.id AS order_id, m.value - b.value AS materials, w.labour, w.machine, w.overhead, p.value AS finished, s.value AS scrap,
       m.value - b.value + w.labour + w.machine + w.overhead - p.value - s.value AS unfinished
  FROM manufacturing.production_order o
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.issue i WHERE i.order_id = o.id) m
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.by_product y WHERE y.order_id = o.id) b
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount) FILTER (WHERE kind = 'LABOUR'), 0) AS labour, coalesce(sum(amount) FILTER (WHERE kind = 'MACHINE'), 0) AS machine,
                             coalesce(sum(amount) FILTER (WHERE kind = 'OVERHEAD'), 0) AS overhead FROM manufacturing.work_cost c WHERE c.order_id = o.id) w
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.output u WHERE u.order_id = o.id) p
  CROSS JOIN LATERAL (SELECT coalesce(sum(value), 0) AS value FROM manufacturing.scrap c WHERE c.order_id = o.id) s;
