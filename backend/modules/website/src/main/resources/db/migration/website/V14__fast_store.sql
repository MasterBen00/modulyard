/* What the store shows in lists and finds in a search, worked out before anybody asks, so a store with very many products stays fast.
   It can always be made again from the products, items, prices and stock. The basket never uses it: it asks for the price and the stock of that moment. */
CREATE TABLE website.listing (
    product_id   uuid PRIMARY KEY,
    company_id   uuid    NOT NULL REFERENCES platform.company,
    item_id      uuid    NOT NULL,
    only_site_id uuid,
    seller_id    uuid,
    brand_id     uuid,
    category_id  uuid,
    -- The category and all above it.
    category_ids uuid[]  NOT NULL,
    address      text    NOT NULL,
    name         text    NOT NULL,
    summary      text,
    picture_id   uuid,
    featured     boolean NOT NULL,
    low          numeric,
    high         numeric,
    was          numeric,
    can          boolean NOT NULL,
    later        boolean NOT NULL,
    remaining    numeric,
    comes_on     date,
    stars        numeric,
    reviews      integer NOT NULL,
    -- How many were ordered here in the last 90 days.
    sold         numeric NOT NULL DEFAULT 0,
    -- Such as "Colour" and "Red" with a tab between them.
    facts        text[]  NOT NULL,
    line         text    NOT NULL,
    words        tsvector NOT NULL,
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('website.listing');
CREATE INDEX ON website.listing (company_id, featured DESC, sold DESC, product_id DESC);
CREATE INDEX ON website.listing (company_id, sold DESC, product_id DESC);
CREATE INDEX ON website.listing (company_id, product_id);
CREATE INDEX ON website.listing (company_id, low, product_id);
CREATE INDEX ON website.listing (company_id, low DESC NULLS LAST, product_id);
CREATE INDEX ON website.listing (company_id, lower(name), product_id);
CREATE INDEX ON website.listing (company_id, brand_id);
CREATE INDEX ON website.listing (company_id, item_id);
CREATE INDEX ON website.listing (seller_id) WHERE seller_id IS NOT NULL;
CREATE INDEX ON website.listing USING gin (words);
CREATE INDEX ON website.listing USING gin (facts);
CREATE INDEX ON website.listing USING gin (category_ids);
CREATE INDEX ON website.listing USING gin (line platform.gin_trgm_ops);

/* The same rows under the same rule: only those of the company at work. PostgreSQL does not use the indexes for words and lists
   on a table with row-level security, as their operators are not marked safe for it. Through this view it can. */
CREATE VIEW website.listing_here AS SELECT * FROM website.listing WHERE company_id = platform.current_company();

CREATE FUNCTION website.product_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM catalogue.note_change(NEW.company_id, NEW.item_id);
    IF TG_OP = 'UPDATE' THEN IF OLD.item_id <> NEW.item_id THEN PERFORM catalogue.note_change(OLD.company_id, OLD.item_id); END IF; END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER note_new AFTER INSERT ON website.product FOR EACH ROW EXECUTE FUNCTION website.product_changed();
CREATE TRIGGER note_change AFTER UPDATE ON website.product FOR EACH ROW WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION website.product_changed();

CREATE FUNCTION website.fact_changed() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE company uuid; product uuid;
BEGIN
    IF TG_OP = 'DELETE' THEN company := OLD.company_id; product := OLD.parent_id; ELSE company := NEW.company_id; product := NEW.parent_id; END IF;
    PERFORM catalogue.note_change(company, p.item_id) FROM website.product p WHERE p.id = product;
    RETURN NULL;
END $$;
CREATE TRIGGER note_change AFTER INSERT OR UPDATE OR DELETE ON website.product_fact FOR EACH ROW EXECUTE FUNCTION website.fact_changed();

CREATE FUNCTION website.review_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM catalogue.note_change(NEW.company_id, p.item_id) FROM website.product p WHERE p.id = NEW.product_id;
    RETURN NULL;
END $$;
CREATE TRIGGER note_change AFTER INSERT OR UPDATE ON website.review FOR EACH ROW EXECUTE FUNCTION website.review_changed();

/* From the moment a company has a website, its changes are followed. */
CREATE FUNCTION website.site_started() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO catalogue.follow VALUES (NEW.company_id) ON CONFLICT DO NOTHING;
    PERFORM catalogue.note_change(NEW.company_id, NULL);
    RETURN NULL;
END $$;
CREATE TRIGGER note_new AFTER INSERT ON website.site FOR EACH ROW EXECUTE FUNCTION website.site_started();
CREATE TRIGGER note_change AFTER UPDATE ON website.site FOR EACH ROW WHEN (OLD.warehouse_id IS DISTINCT FROM NEW.warehouse_id) EXECUTE FUNCTION website.site_started();
INSERT INTO catalogue.follow SELECT company_id FROM website.site ON CONFLICT DO NOTHING;
INSERT INTO catalogue.change (company_id) SELECT company_id FROM website.site;

/* Everybody who looked at a page waited for the one row that counts all visits. Now there are 16 of them, and reports add them up. */
ALTER TABLE website.visit ADD COLUMN part smallint NOT NULL DEFAULT 0;
ALTER TABLE website.visit DROP CONSTRAINT visit_company_id_day_path_key;
ALTER TABLE website.visit ADD UNIQUE (company_id, day, path, part);
