CALL platform.open_module_schema('catalogue');

CREATE TABLE catalogue.category (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    parent_id  uuid,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.category (company_id, id),
    CHECK (parent_id <> id)
);
CREATE TABLE catalogue.brand (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (company_id, id)
);
-- A unit can be a number of another one, such as 1 dozen = 12 pieces.
CREATE TABLE catalogue.unit (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    symbol       text    NOT NULL,
    base_unit_id uuid,
    factor       numeric CHECK (factor > 0),
    decimals     integer NOT NULL DEFAULT 0 CHECK (decimals BETWEEN 0 AND 6),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, base_unit_id) REFERENCES catalogue.unit (company_id, id),
    CHECK (base_unit_id <> id),
    CHECK ((base_unit_id IS NULL) = (factor IS NULL))
);
CREATE TABLE catalogue.tax_group (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    source     text,
    UNIQUE (company_id, id)
);
CREATE TABLE catalogue.tax_rate (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    starts_on  date    NOT NULL,
    percent    numeric NOT NULL CHECK (percent BETWEEN 0 AND 1000),
    UNIQUE (company_id, parent_id, starts_on),
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.tax_group (company_id, id)
);
CREATE TABLE catalogue.item (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid NOT NULL REFERENCES platform.company,
    name          text NOT NULL CHECK (btrim(name) <> ''),
    code          text,
    barcode       text,
    kind          text NOT NULL CHECK (kind IN ('GOODS', 'SERVICE', 'BUNDLE', 'NON_STOCK')),
    state         text NOT NULL CHECK (state IN ('DRAFT', 'ACTIVE', 'DISCONTINUED')),
    category_id   uuid,
    brand_id      uuid,
    unit_id       uuid NOT NULL,
    tags          text[],
    sales_price   numeric CHECK (sales_price >= 0),
    cost          numeric CHECK (cost >= 0),
    tax_group_id  uuid,
    description   text,
    variant_of_id uuid,
    variant       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id),
    FOREIGN KEY (company_id, brand_id) REFERENCES catalogue.brand (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id),
    FOREIGN KEY (company_id, variant_of_id) REFERENCES catalogue.item (company_id, id),
    UNIQUE (company_id, variant_of_id, variant)
);
CREATE UNIQUE INDEX item_code ON catalogue.item (company_id, lower(code));
CREATE TABLE catalogue.item_pack (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    unit_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    barcode    text,
    price      numeric CHECK (price >= 0),
    UNIQUE (company_id, parent_id, unit_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE TABLE catalogue.item_option (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    choices    text[]  NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.item (company_id, id)
);
CREATE TABLE catalogue.bundle_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    CHECK (item_id <> parent_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
-- Every barcode of every item and pack in one place, so one code can only ever mean one thing.
CREATE TABLE catalogue.barcode (
    company_id uuid    NOT NULL REFERENCES platform.company,
    code       text    NOT NULL,
    item_id    uuid    NOT NULL,
    unit_id    uuid    NOT NULL,
    quantity   numeric NOT NULL,
    PRIMARY KEY (company_id, code),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES catalogue.unit (company_id, id)
);
CREATE INDEX ON catalogue.barcode (company_id, item_id);
CREATE TABLE catalogue.price_list (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid    NOT NULL REFERENCES platform.company,
    name          text    NOT NULL CHECK (btrim(name) <> ''),
    currency_code text    NOT NULL CHECK (currency_code ~ '^[A-Z]{3}$'),
    everyone      boolean NOT NULL DEFAULT false,
    customer_tags text[],
    starts_on     date,
    ends_on       date,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on)
);
CREATE TABLE catalogue.price_list_customer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    contact_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.price_list (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE catalogue.price_rule (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    parent_id    uuid    NOT NULL,
    position     integer NOT NULL,
    item_id      uuid,
    category_id  uuid,
    min_quantity numeric NOT NULL DEFAULT 1 CHECK (min_quantity > 0),
    price        numeric CHECK (price >= 0),
    discount     numeric CHECK (discount BETWEEN 0 AND 100),
    CHECK (item_id IS NULL OR category_id IS NULL),
    CHECK ((price IS NULL) <> (discount IS NULL)),
    FOREIGN KEY (company_id, parent_id) REFERENCES catalogue.price_list (company_id, id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id)
);

DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['category', 'brand', 'unit', 'tax_group', 'item', 'price_list'] LOOP
        CALL platform.make_record_table(('catalogue.' || name)::regclass);
        EXECUTE format('CREATE INDEX ON catalogue.%I USING gin (name platform.gin_trgm_ops)', name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['category', 'brand', 'unit', 'tax_group', 'tax_rate', 'item', 'item_pack', 'item_option', 'bundle_part',
            'barcode', 'price_list', 'price_list_customer', 'price_rule'] LOOP
        CALL platform.protect_company_table(('catalogue.' || name)::regclass);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['tax_rate', 'item_pack', 'item_option', 'bundle_part', 'price_list_customer', 'price_rule'] LOOP
        EXECUTE format('CREATE INDEX ON catalogue.%I (company_id, parent_id)', name);
    END LOOP;
END $$;
CREATE INDEX ON catalogue.item USING gin (code platform.gin_trgm_ops);
CREATE INDEX ON catalogue.item USING gin (barcode platform.gin_trgm_ops);
CREATE INDEX ON catalogue.item (company_id, category_id);
