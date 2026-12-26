-- Somebody who comes with the item, such as the driver of a crane.
CREATE TABLE rental.operator_job (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    contract_id  uuid    NOT NULL,
    person_id    uuid    NOT NULL REFERENCES platform.app_user,
    starts_on    date    NOT NULL,
    ends_on      date    NOT NULL,
    state        text    NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'CHARGED', 'CANCELLED')),
    hour_price   numeric NOT NULL CHECK (hour_price >= 0),
    least_hours  numeric CHECK (least_hours > 0),
    hours        numeric CHECK (hours > 0),
    tax_group_id uuid,
    note         text,
    charge_id    uuid,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    CHECK (state <> 'CHARGED' OR (hours IS NOT NULL AND charge_id IS NOT NULL)),
    FOREIGN KEY (company_id, contract_id) REFERENCES rental.contract (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
CALL platform.make_record_table('rental.operator_job');
CALL platform.protect_company_table('rental.operator_job');
CREATE INDEX ON rental.operator_job (company_id, contract_id);
CREATE INDEX ON rental.operator_job (company_id, person_id, starts_on);
ALTER TABLE rental.charge DROP CONSTRAINT charge_kind_check;
ALTER TABLE rental.charge ADD CONSTRAINT charge_kind_check CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'METER', 'FUEL', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER', 'COVER', 'OPERATOR'));
CREATE TABLE rental.operator_told (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    job_id     uuid NOT NULL,
    person_id  uuid NOT NULL REFERENCES platform.app_user,
    starts_on  date NOT NULL,
    ends_on    date NOT NULL,
    UNIQUE (company_id, job_id, person_id, starts_on, ends_on),
    FOREIGN KEY (company_id, job_id) REFERENCES rental.operator_job (company_id, id)
);
CALL platform.protect_company_table('rental.operator_told');
