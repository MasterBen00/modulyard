CREATE TABLE pos.assortment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL,
    state        text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'REVIEWED', 'PUBLISHED')),
    reviewed_at  timestamptz,
    published_at timestamptz,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('pos.assortment');
CALL platform.protect_company_table('pos.assortment');

CREATE TABLE pos.assortment_shop (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL,
    parent_id  uuid NOT NULL,
    position   integer NOT NULL,
    rules_id   uuid NOT NULL,
    UNIQUE (company_id, parent_id, rules_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.assortment (company_id, id),
    FOREIGN KEY (company_id, rules_id) REFERENCES pos.shop_rules (company_id, id)
);
CALL platform.protect_company_table('pos.assortment_shop');

CREATE TABLE pos.assortment_item (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL,
    parent_id  uuid NOT NULL,
    position   integer NOT NULL,
    item_id    uuid NOT NULL,
    UNIQUE (company_id, parent_id, item_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.assortment (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('pos.assortment_item');

ALTER TABLE pos.shop_rules ADD COLUMN assortment_id uuid,
    ADD FOREIGN KEY (company_id, assortment_id) REFERENCES pos.assortment (company_id, id);

CREATE FUNCTION pos.in_assortment(release uuid, item uuid, family uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT release IS NULL OR EXISTS (
        SELECT 1 FROM pos.assortment_item a WHERE a.parent_id = release AND a.item_id IN (item, family)
    )
$$;
