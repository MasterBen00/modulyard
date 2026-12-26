-- Tools that quality is measured with, and when somebody last made sure they show the truth.
CREATE TABLE manufacturing.gauge (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    serial       text,
    measures     text,
    centre_id    uuid,
    every_months integer NOT NULL CHECK (every_months BETWEEN 1 AND 120),
    state        text    NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'GOOD', 'FAILED')),
    checked_on   date,
    due_on       date,
    note         text,
    UNIQUE (company_id, id),
    CHECK ((state = 'NEW') = (checked_on IS NULL)),
    FOREIGN KEY (company_id, centre_id) REFERENCES manufacturing.work_centre (company_id, id)
);
CALL platform.make_record_table('manufacturing.gauge');
CALL platform.protect_company_table('manufacturing.gauge');
CREATE TABLE manufacturing.calibration (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL,
    gauge_id    uuid NOT NULL,
    date        date NOT NULL,
    done_by     text NOT NULL,
    certificate text,
    result      text NOT NULL CHECK (result IN ('GOOD', 'ADJUSTED', 'FAILED')),
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, gauge_id) REFERENCES manufacturing.gauge (company_id, id)
);
CALL platform.make_record_table('manufacturing.calibration');
CALL platform.protect_company_table('manufacturing.calibration');
CREATE INDEX ON manufacturing.calibration (company_id, gauge_id, date);
CREATE TABLE manufacturing.calibration_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    real       numeric NOT NULL,
    shown      numeric NOT NULL,
    allowed    numeric NOT NULL CHECK (allowed >= 0),
    ok         boolean,
    FOREIGN KEY (company_id, parent_id) REFERENCES manufacturing.calibration (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('manufacturing.calibration_line');
ALTER TABLE manufacturing.quality_question ADD COLUMN gauge_id uuid, ADD FOREIGN KEY (company_id, gauge_id) REFERENCES manufacturing.gauge (company_id, id);
ALTER TABLE manufacturing.quality_answer ADD COLUMN gauge_id uuid, ADD FOREIGN KEY (company_id, gauge_id) REFERENCES manufacturing.gauge (company_id, id);
CREATE INDEX ON manufacturing.quality_answer (company_id, gauge_id) WHERE gauge_id IS NOT NULL;
