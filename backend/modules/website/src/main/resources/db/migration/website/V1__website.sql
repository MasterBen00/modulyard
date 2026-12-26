CALL platform.open_module_schema('website');

-- Everybody who has the address of one of these can see it, as they are made for the website.
CREATE TABLE website.picture (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    name         text        NOT NULL,
    content_type text        NOT NULL,
    size         bigint      NOT NULL,
    user_id      uuid        REFERENCES platform.app_user,
    created_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id)
);
CREATE TABLE website.site (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL UNIQUE REFERENCES platform.company,
    address      text    NOT NULL UNIQUE CHECK (address ~ '^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$'),
    online       boolean NOT NULL DEFAULT false,
    shop         boolean NOT NULL DEFAULT false,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    tagline      text,
    description  text,
    color        text    NOT NULL DEFAULT '#0b6cff' CHECK (color ~ '^#[0-9a-f]{6}$'),
    font         text    NOT NULL DEFAULT 'MODERN' CHECK (font IN ('MODERN', 'CLASSIC', 'FRIENDLY')),
    corners      text    NOT NULL DEFAULT 'SOFT' CHECK (corners IN ('SQUARE', 'SOFT', 'ROUND')),
    logo_id      uuid,
    header       jsonb   NOT NULL DEFAULT '[]',
    footer       jsonb   NOT NULL DEFAULT '[]',
    footer_text  text,
    email        text,
    phone        text,
    place        text,
    hours        text,
    tax_included boolean NOT NULL DEFAULT true,
    warehouse_id uuid,
    pay_cash     boolean NOT NULL DEFAULT true,
    pay_bank     boolean NOT NULL DEFAULT false,
    pay_test     boolean NOT NULL DEFAULT false,
    bank_text    text,
    account_id   uuid,
    cash_id      uuid,
    hold_hours   integer NOT NULL DEFAULT 48 CHECK (hold_hours BETWEEN 1 AND 720),
    return_days  integer NOT NULL DEFAULT 14 CHECK (return_days BETWEEN 0 AND 365),
    invoices     boolean NOT NULL DEFAULT true,
    terms_link   text,
    changes      integer NOT NULL DEFAULT 1,
    salt         uuid    NOT NULL DEFAULT gen_random_uuid(),
    FOREIGN KEY (company_id, logo_id) REFERENCES website.picture (company_id, id),
    FOREIGN KEY (company_id, cash_id) REFERENCES accounting.account (company_id, id),
    FOREIGN KEY (company_id, account_id) REFERENCES accounting.account (company_id, id)
);

-- "draft" is what we edit. "live" is a whole copy made when somebody publishes, so visitors never see half a change.
CREATE TABLE website.page (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    title        text    NOT NULL CHECK (btrim(title) <> ''),
    kind         text    NOT NULL DEFAULT 'PAGE' CHECK (kind IN ('PAGE', 'POST')),
    address      text    NOT NULL CHECK (address = '' OR address ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'LIVE', 'CHANGED', 'OFFLINE')),
    date         date    NOT NULL,
    summary      text,
    search_title text,
    search_text  text,
    hidden       boolean NOT NULL DEFAULT false,
    draft        jsonb   NOT NULL DEFAULT '[]',
    live         jsonb,
    published_at timestamptz,
    CHECK ((state IN ('LIVE', 'CHANGED')) <= (live IS NOT NULL)),
    CHECK (kind = 'PAGE' OR address <> ''),
    UNIQUE (company_id, id)
);
CREATE INDEX page_title ON website.page USING gin (title platform.gin_trgm_ops);

CREATE TABLE website.redirect (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    from_path  text NOT NULL CHECK (from_path ~ '^/[^ ?#]*$'),
    to_path    text NOT NULL,
    UNIQUE (company_id, id)
);

CREATE TABLE website.product (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    item_id      uuid    NOT NULL,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    address      text    NOT NULL CHECK (address ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    online       boolean NOT NULL DEFAULT false,
    featured     boolean NOT NULL DEFAULT false,
    summary      text,
    about        text,
    search_title text,
    search_text  text,
    without_stock boolean NOT NULL DEFAULT false,
    pictures     uuid[]  NOT NULL DEFAULT '{}',
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    UNIQUE (company_id, address),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX product_name ON website.product USING gin (name platform.gin_trgm_ops);
CREATE INDEX product_online ON website.product (company_id, id) WHERE online;
CREATE TABLE website.related_product (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    product_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES website.product (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
CREATE TABLE website.category_address (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    category_id uuid NOT NULL,
    address     text NOT NULL,
    UNIQUE (company_id, category_id),
    UNIQUE (company_id, address),
    FOREIGN KEY (company_id, category_id) REFERENCES catalogue.category (company_id, id)
);

CREATE TABLE website.coupon (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    code       text    NOT NULL CHECK (code ~ '^[A-Z0-9-]{3,30}$'),
    kind       text    NOT NULL CHECK (kind IN ('PERCENT', 'AMOUNT', 'DELIVERY')),
    value      numeric CHECK (value > 0),
    starts_on  date,
    ends_on    date,
    least      numeric CHECK (least >= 0),
    most_uses  integer CHECK (most_uses > 0),
    once       boolean NOT NULL DEFAULT false,
    used       integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    CHECK ((kind = 'DELIVERY') = (value IS NULL)),
    CHECK (kind <> 'PERCENT' OR value <= 100)
);
CREATE TABLE website.delivery_way (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    kind         text    NOT NULL CHECK (kind IN ('DELIVER', 'COLLECT')),
    places       text[],
    place        text,
    takes        text,
    charge       numeric NOT NULL DEFAULT 0 CHECK (charge >= 0),
    free_from    numeric CHECK (free_from >= 0),
    tax_group_id uuid,
    sort         integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);

-- Somebody who proved that an email address is theirs. There are no passwords.
CREATE TABLE website.customer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    email      text        NOT NULL CHECK (email = lower(email)),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, email)
);
CREATE TABLE website.customer_address (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    customer_id uuid NOT NULL,
    name        text NOT NULL,
    phone       text,
    line1       text NOT NULL,
    line2       text,
    city        text NOT NULL,
    postcode    text,
    used_at     timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, customer_id) REFERENCES website.customer (company_id, id)
);
CREATE TABLE website.sign_in (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    token_hash bytea       NOT NULL UNIQUE,
    email      text        NOT NULL,
    ends_at    timestamptz NOT NULL
);
CREATE TABLE website.customer_session (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    token_hash  bytea       NOT NULL UNIQUE,
    customer_id uuid        NOT NULL,
    ends_at     timestamptz NOT NULL,
    FOREIGN KEY (company_id, customer_id) REFERENCES website.customer (company_id, id)
);

CREATE TABLE website.cart (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    token_hash bytea       NOT NULL UNIQUE,
    state      text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'ORDERED')),
    kind       text        NOT NULL DEFAULT 'DELIVER' CHECK (kind IN ('DELIVER', 'COLLECT')),
    name       text,
    email      text,
    phone      text,
    line1      text,
    line2      text,
    city       text,
    postcode   text,
    note       text,
    way_id     uuid,
    pay        text,
    coupon     text,
    code       text,
    worth      numeric     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    CHECK ((state = 'ORDERED') = (code IS NOT NULL))
);
CREATE INDEX ON website.cart (company_id, created_at);
CREATE TABLE website.cart_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    cart_id    uuid    NOT NULL,
    item_id    uuid    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    UNIQUE (company_id, cart_id, item_id),
    FOREIGN KEY (company_id, cart_id) REFERENCES website.cart (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);

-- A cart is locked while it is ordered and then keeps the order's code, so it gives one order whatever people press.
CREATE TABLE website.store_order (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    number      text        NOT NULL,
    code        text        NOT NULL,
    order_id    uuid        NOT NULL,
    contact_id  uuid        NOT NULL,
    date        date        NOT NULL,
    state       text        NOT NULL CHECK (state IN ('WAITING', 'OPEN', 'SENT', 'EXPIRED', 'CANCELLED')),
    pay         text        NOT NULL CHECK (pay IN ('CASH', 'BANK', 'TEST')),
    name        text        NOT NULL,
    email       text        NOT NULL,
    phone       text,
    address     text,
    note        text,
    collect     boolean     NOT NULL DEFAULT false,
    way         text,
    coupon_id   uuid,
    saved       numeric     NOT NULL DEFAULT 0,
    delivery    numeric     NOT NULL DEFAULT 0,
    total       numeric     NOT NULL,
    how         text,
    by_stock    boolean     NOT NULL DEFAULT false,
    pay_by      timestamptz,
    paid_on     date,
    receipt_id  uuid,
    refund_id   uuid,
    ready_on    date,
    sent_on     date,
    UNIQUE (company_id, id),
    UNIQUE (company_id, order_id),
    UNIQUE (company_id, code),
    CHECK (state <> 'WAITING' OR pay_by IS NOT NULL),
    FOREIGN KEY (company_id, order_id) REFERENCES sales.sales_order (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, coupon_id) REFERENCES website.coupon (company_id, id),
    FOREIGN KEY (company_id, receipt_id) REFERENCES accounting.receipt (company_id, id),
    FOREIGN KEY (company_id, refund_id) REFERENCES accounting.receipt (company_id, id)
);
CREATE INDEX ON website.store_order (company_id, lower(email));
CREATE INDEX store_order_number ON website.store_order USING gin (number platform.gin_trgm_ops);
CREATE INDEX store_order_name ON website.store_order USING gin (name platform.gin_trgm_ops);

CREATE TABLE website.message (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    title      text NOT NULL,
    state      text NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'DONE')),
    page_id    uuid,
    date       date NOT NULL,
    email      text,
    text       text NOT NULL,
    note       text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, page_id) REFERENCES website.page (company_id, id)
);
CREATE INDEX message_title ON website.message USING gin (title platform.gin_trgm_ops);

-- Only counts are kept. A visitor is a scrambled word that is removed the next day.
CREATE TABLE website.visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    day        date    NOT NULL,
    path       text    NOT NULL,
    visits     integer NOT NULL DEFAULT 0,
    visitors   integer NOT NULL DEFAULT 0,
    UNIQUE (company_id, day, path)
);
CREATE TABLE website.visitor (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid  NOT NULL REFERENCES platform.company,
    day        date  NOT NULL,
    path       text  NOT NULL,
    word       bytea NOT NULL,
    UNIQUE (company_id, day, path, word)
);

CALL platform.make_record_table('website.page');
CALL platform.make_record_table('website.redirect');
CALL platform.make_record_table('website.product');
CALL platform.make_record_table('website.coupon');
CALL platform.make_record_table('website.delivery_way');
CALL platform.make_record_table('website.store_order');
CALL platform.make_record_table('website.message');
CREATE UNIQUE INDEX page_address ON website.page (company_id, kind, address) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX redirect_from ON website.redirect (company_id, from_path) WHERE archived_at IS NULL;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['picture', 'site', 'page', 'redirect', 'product', 'related_product', 'category_address', 'coupon', 'delivery_way', 'customer', 'customer_address', 'sign_in', 'customer_session',
        'cart', 'cart_line', 'store_order', 'message', 'visit', 'visitor'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'website.' || t);
    END LOOP;
END $$;
-- A visitor names the site, not the company. This shows only the one site whose address was asked for.
CREATE POLICY visitors_find ON website.site FOR SELECT USING (address = current_setting('modulyard.site', true));
