ALTER TABLE website.buyer ADD COLUMN purchase_approval boolean NOT NULL DEFAULT false,
    ADD COLUMN approves_purchases boolean NOT NULL DEFAULT false;

CREATE TABLE website.purchase_request (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    site_id      uuid,
    cart_id      uuid NOT NULL,
    buyer_id     uuid NOT NULL,
    contact_id   uuid NOT NULL,
    state        text NOT NULL CHECK (state IN ('WAITING', 'APPROVED', 'REJECTED', 'REPLACED', 'ORDERED')),
    snapshot     jsonb NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    decided_by   uuid,
    decided_at   timestamptz,
    order_id     uuid,
    FOREIGN KEY (company_id, cart_id) REFERENCES website.cart (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, buyer_id) REFERENCES website.buyer (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, decided_by) REFERENCES website.buyer (company_id, id),
    FOREIGN KEY (company_id, order_id) REFERENCES website.store_order (company_id, id)
);
CALL platform.protect_company_table('website.purchase_request');
CREATE UNIQUE INDEX ON website.purchase_request (company_id, cart_id) WHERE state <> 'REPLACED';
CREATE INDEX ON website.purchase_request (company_id, contact_id, created_at DESC);
