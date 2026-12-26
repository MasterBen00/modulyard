-- More websites of one company, such as one for each brand. The store's settings, customers and orders are shared.
CREATE TABLE website.other_site (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    address     text    NOT NULL UNIQUE CHECK (address ~ '^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$'),
    online      boolean NOT NULL DEFAULT false,
    shop        boolean NOT NULL DEFAULT true,
    brand_id    uuid,
    category_id uuid,
    tagline     text,
    description text,
    color       text    NOT NULL DEFAULT '#0b6cff' CHECK (color ~ '^#[0-9a-f]{6}$'),
    font        text    NOT NULL DEFAULT 'MODERN' CHECK (font IN ('MODERN', 'CLASSIC', 'FRIENDLY')),
    corners     text    NOT NULL DEFAULT 'SOFT' CHECK (corners IN ('SQUARE', 'SOFT', 'ROUND')),
    logo_id     uuid,
    footer_text text,
    email       text,
    phone       text,
    place       text,
    hours       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, brand_id) REFERENCES catalogue.brand (company_id, id),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id),
    FOREIGN KEY (company_id, logo_id) REFERENCES website.picture (company_id, id)
);
CALL platform.make_record_table('website.other_site');
CALL platform.protect_company_table('website.other_site');
CREATE POLICY visitors_find ON website.other_site FOR SELECT USING (address = current_setting('modulyard.site', true));

CREATE TABLE website.other_site_link (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    menu       text    NOT NULL CHECK (menu IN ('TOP', 'BOTTOM')),
    title      text    NOT NULL,
    leads_to   text    NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES website.other_site (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON website.other_site_link (parent_id);
CALL platform.protect_company_table('website.other_site_link');

-- Which of the other websites this visit is on. Empty is the main one.
CREATE FUNCTION website.this_site() RETURNS uuid LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('modulyard.other_site', true), '')::uuid $$;

ALTER TABLE website.page ADD COLUMN site_id uuid;
ALTER TABLE website.page ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.redirect ADD COLUMN site_id uuid;
ALTER TABLE website.redirect ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.product ADD COLUMN only_site_id uuid;
ALTER TABLE website.product ADD FOREIGN KEY (company_id, only_site_id) REFERENCES website.other_site (company_id, id);
-- Each website has its own first page, and its own page called about.
DROP INDEX website.page_address;
CREATE UNIQUE INDEX page_address ON website.page (company_id, kind, address, site_id) NULLS NOT DISTINCT WHERE archived_at IS NULL;
DROP INDEX website.redirect_from;
CREATE UNIQUE INDEX redirect_from ON website.redirect (company_id, from_path, site_id) NULLS NOT DISTINCT WHERE archived_at IS NULL;
-- Where it began, so that emails lead back to the same website.
ALTER TABLE website.cart ADD COLUMN site_id uuid DEFAULT website.this_site();
ALTER TABLE website.cart ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.store_order ADD COLUMN site_id uuid DEFAULT website.this_site();
ALTER TABLE website.store_order ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.stock_wait ADD COLUMN site_id uuid DEFAULT website.this_site();
ALTER TABLE website.stock_wait ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.question ADD COLUMN site_id uuid DEFAULT website.this_site();
ALTER TABLE website.question ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);
ALTER TABLE website.buyer ADD COLUMN site_id uuid DEFAULT website.this_site();
ALTER TABLE website.buyer ADD FOREIGN KEY (company_id, site_id) REFERENCES website.other_site (company_id, id);

-- Whether a product is sold on the website of this visit. A category counts with everything below it.
CREATE FUNCTION website.shown_here(only_on uuid, category uuid, brand uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT CASE WHEN website.this_site() IS NULL THEN only_on IS NULL
           ELSE (only_on IS NULL OR only_on = website.this_site()) AND EXISTS (
               SELECT 1 FROM website.other_site s WHERE s.id = website.this_site() AND (s.brand_id IS NULL OR s.brand_id = brand)
                  AND (s.category_id IS NULL OR s.category_id IN (
                      WITH RECURSIVE up AS (SELECT c.id, c.parent_id, 1 AS steps FROM catalogue.category c WHERE c.id = category
                                            UNION ALL SELECT c.id, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 30)
                      SELECT up.id FROM up))) END $$;
