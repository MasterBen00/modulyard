-- Pieces that stay together from step to step, such as twenty shirts of one size. Whoever does a step with a bundle is paid by the piece.
ALTER TABLE manufacturing.material_step ADD COLUMN piece_rate numeric CHECK (piece_rate >= 0);
ALTER TABLE manufacturing.work_order ADD COLUMN piece_rate numeric CHECK (piece_rate >= 0);

CREATE TABLE manufacturing.bundle (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    order_id   uuid    NOT NULL,
    code       text    NOT NULL,
    quantity   numeric NOT NULL CHECK (quantity > 0),
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, order_id) REFERENCES manufacturing.production_order (company_id, id)
);
CREATE INDEX ON manufacturing.bundle (company_id, order_id);
CALL platform.protect_company_table('manufacturing.bundle');

CREATE TABLE manufacturing.bundle_work (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    bundle_id  uuid        NOT NULL,
    work_id    uuid        NOT NULL,
    person_id  uuid        NOT NULL REFERENCES platform.app_user,
    good       numeric     NOT NULL CHECK (good >= 0),
    lost       numeric     NOT NULL CHECK (lost >= 0),
    rate       numeric     NOT NULL,
    pay        numeric     NOT NULL,
    date       date        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, bundle_id, work_id),
    FOREIGN KEY (company_id, bundle_id) REFERENCES manufacturing.bundle (company_id, id),
    FOREIGN KEY (company_id, work_id) REFERENCES manufacturing.work_order (company_id, id)
);
CREATE INDEX ON manufacturing.bundle_work (company_id, person_id, date);
CALL platform.protect_company_table('manufacturing.bundle_work');
