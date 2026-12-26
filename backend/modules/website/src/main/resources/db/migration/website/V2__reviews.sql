-- What customers think of a product, what they want to remember, and who waits for something that is sold out.
CREATE TABLE website.review (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    title       text    NOT NULL,
    product_id  uuid    NOT NULL,
    stars       integer NOT NULL CHECK (stars BETWEEN 1 AND 5),
    state       text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'SHOWN', 'HIDDEN')),
    date        date    NOT NULL,
    name        text    NOT NULL,
    email       text    NOT NULL CHECK (email = lower(email)),
    text        text,
    answer      text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, product_id, email),
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
CALL platform.make_record_table('website.review');
CREATE TABLE website.wish (
    company_id  uuid        NOT NULL REFERENCES platform.company,
    customer_id uuid        NOT NULL,
    product_id  uuid        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, customer_id, product_id),
    FOREIGN KEY (company_id, customer_id) REFERENCES website.customer (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
-- One mail is sent when it is back, and the row is gone.
CREATE TABLE website.stock_wait (
    company_id uuid        NOT NULL REFERENCES platform.company,
    item_id    uuid        NOT NULL,
    product_id uuid        NOT NULL,
    email      text        NOT NULL CHECK (email = lower(email)),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, item_id, email),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, product_id) REFERENCES website.product (company_id, id)
);
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['review', 'wish', 'stock_wait'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'website.' || t);
    END LOOP;
END $$;
