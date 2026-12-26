-- One mail about a basket somebody left behind, only when that person ticked the box for it.
ALTER TABLE website.site ADD COLUMN remind boolean NOT NULL DEFAULT false;
ALTER TABLE website.cart
    ADD COLUMN remind_me   boolean NOT NULL DEFAULT false,
    ADD COLUMN reminded_at timestamptz,
    ADD COLUMN back_hash   bytea UNIQUE;
