-- Which reader stands beside a till, as the connected service knows it.
ALTER TABLE pos.till ADD COLUMN reader text, ADD COLUMN reader_name text;
ALTER TABLE pos.method ADD COLUMN on_reader boolean NOT NULL DEFAULT false;
-- A payment that a till sent to its card reader. It is here before the reader asks for the card, so no money is ever lost sight of.
CREATE TABLE pos.card_payment (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    -- Made by the till. Asking twice finds this one.
    client_key   text        NOT NULL,
    -- The bill it is for. When the till was closed halfway, the bill finds its payment again.
    bill_key     text,
    name         text        NOT NULL,
    till_id      uuid        NOT NULL,
    shift_id     uuid        NOT NULL,
    method_id    uuid        NOT NULL,
    reader       text        NOT NULL,
    reader_name  text,
    amount       numeric     NOT NULL CHECK (amount > 0),
    currency     text        NOT NULL,
    asked_at     timestamptz NOT NULL DEFAULT now(),
    reference    text,
    state        text        NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'PAID', 'FAILED', 'CANCELLED')),
    problem      text,
    sale_id      uuid,
    -- Set on money that goes back to the card of this earlier payment.
    refund_of_id uuid,
    -- Somebody looked at a payment without a receipt, or a refund that did not arrive.
    settled      boolean     NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    UNIQUE (company_id, client_key),
    FOREIGN KEY (company_id, till_id) REFERENCES pos.till (company_id, id),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id),
    FOREIGN KEY (company_id, method_id) REFERENCES pos.method (company_id, id),
    FOREIGN KEY (company_id, sale_id) REFERENCES pos.sale (company_id, id),
    FOREIGN KEY (company_id, refund_of_id) REFERENCES pos.card_payment (company_id, id)
);
CALL platform.make_record_table('pos.card_payment');
CALL platform.protect_company_table('pos.card_payment');
CREATE UNIQUE INDEX ON pos.card_payment (company_id, reference) WHERE refund_of_id IS NULL;
CREATE INDEX ON pos.card_payment (company_id, bill_key);
CREATE INDEX ON pos.card_payment (company_id, sale_id);
CREATE INDEX ON pos.card_payment (company_id, refund_of_id);
CREATE INDEX ON pos.card_payment (company_id, till_id) WHERE state = 'WAITING';
