-- What a sensor or a person measures on an asset, such as its temperature, and between which values all is well.
CREATE TABLE assets.condition (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    asset_id     uuid    NOT NULL,
    unit         text    NOT NULL CHECK (btrim(unit) <> ''),
    low          numeric,
    high         numeric,
    in_a_row     integer NOT NULL DEFAULT 1 CHECK (in_a_row BETWEEN 1 AND 20),
    silent_hours integer CHECK (silent_hours BETWEEN 1 AND 8760),
    breakdown    boolean NOT NULL DEFAULT false,
    state        text    NOT NULL DEFAULT 'NONE' CHECK (state IN ('NONE', 'NORMAL', 'LOW', 'HIGH')),
    last_value   numeric,
    last_at      timestamptz,
    -- How many values in a row were outside.
    outside      integer NOT NULL DEFAULT 0,
    since        timestamptz,
    note         text,
    UNIQUE (company_id, id),
    CHECK (low IS NOT NULL OR high IS NOT NULL),
    CHECK (low < high),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id)
);
CALL platform.make_record_table('assets.condition');
CALL platform.protect_company_table('assets.condition');
CREATE INDEX ON assets.condition (asset_id);

CREATE TABLE assets.condition_value (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    condition_id uuid        NOT NULL,
    at           timestamptz NOT NULL,
    value        numeric     NOT NULL,
    UNIQUE (company_id, condition_id, at),
    FOREIGN KEY (company_id, condition_id) REFERENCES assets.condition (company_id, id)
);
CALL platform.protect_company_table('assets.condition_value');
