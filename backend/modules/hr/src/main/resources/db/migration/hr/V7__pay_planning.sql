-- What a position usually pays each month. It says nothing about one person.
CREATE TABLE hr.pay_band (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    lowest     numeric NOT NULL CHECK (lowest > 0),
    highest    numeric NOT NULL,
    note       text,
    CHECK (highest >= lowest),
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('hr.pay_band');
CALL platform.protect_company_table('hr.pay_band');
CREATE TABLE hr.pay_band_position (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    parent_id   uuid    NOT NULL,
    position    integer NOT NULL,
    position_id uuid    NOT NULL,
    UNIQUE (company_id, position_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES hr.pay_band (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, position_id) REFERENCES hr.position (company_id, id)
);
CALL platform.protect_company_table('hr.pay_band_position');
-- One round of raises, planned before anything changes.
CREATE TABLE hr.pay_plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    starts_on  date NOT NULL,
    budget     numeric CHECK (budget >= 0),
    state      text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE')),
    done_on    date,
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('hr.pay_plan');
CALL platform.protect_company_table('hr.pay_plan');
-- The new wage is encrypted like the wage itself, and bound to its plan and contract.
CREATE TABLE hr.pay_proposal (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    plan_id     uuid        NOT NULL,
    contract_id uuid        NOT NULL,
    sealed      bytea       NOT NULL,
    user_id     uuid        REFERENCES platform.app_user,
    changed_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, plan_id, contract_id),
    FOREIGN KEY (company_id, plan_id) REFERENCES hr.pay_plan (company_id, id),
    FOREIGN KEY (company_id, contract_id) REFERENCES hr.contract (company_id, id)
);
CALL platform.protect_company_table('hr.pay_proposal');
