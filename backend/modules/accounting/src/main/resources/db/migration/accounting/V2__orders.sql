-- Which line of an order a delivered, returned, billed or credited line belongs to. Quantities are in the item's own unit.
CREATE TABLE accounting.order_link (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id       uuid    NOT NULL REFERENCES platform.company,
    order_type       text    NOT NULL,
    order_id         uuid    NOT NULL,
    order_line_id    uuid    NOT NULL,
    way              text    NOT NULL CHECK (way IN ('MOVED', 'BACK', 'BILLED', 'CREDITED')),
    document_type    text    NOT NULL,
    document_id      uuid    NOT NULL,
    document_line_id uuid    NOT NULL,
    quantity         numeric NOT NULL,
    value            numeric NOT NULL DEFAULT 0,
    moved_on         date,
    state            text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'DONE', 'CANCELLED'))
);
CREATE INDEX ON accounting.order_link (company_id, order_id);
CREATE INDEX ON accounting.order_link (company_id, document_id);
CALL platform.protect_company_table('accounting.order_link');
