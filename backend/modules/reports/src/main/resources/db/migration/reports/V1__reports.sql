CALL platform.open_module_schema('reports');

-- A report somebody built. The definition is checked when it is saved and again when it runs.
CREATE TABLE reports.saved_report (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    owner_id   uuid        NOT NULL REFERENCES platform.app_user,
    shared     boolean     NOT NULL DEFAULT false,
    definition jsonb       NOT NULL,
    version    integer     NOT NULL DEFAULT 1,
    changed_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id)
);

CREATE TABLE reports.dashboard (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    name       text        NOT NULL CHECK (btrim(name) <> ''),
    owner_id   uuid        NOT NULL REFERENCES platform.app_user,
    shared     boolean     NOT NULL DEFAULT false,
    widgets    jsonb       NOT NULL,
    version    integer     NOT NULL DEFAULT 1,
    changed_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE reports.target (
    company_id uuid    NOT NULL REFERENCES platform.company,
    figure     text    NOT NULL,
    month      date    NOT NULL CHECK (extract(day FROM month) = 1),
    amount     numeric NOT NULL,
    PRIMARY KEY (company_id, figure, month)
);

CREATE TABLE reports.schedule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    owner_id   uuid    NOT NULL REFERENCES platform.app_user,
    -- Either a report of a module, by its key, or a saved one.
    report     text,
    saved_id   uuid,
    answers    jsonb   NOT NULL DEFAULT '{}',
    preset     text    NOT NULL,
    format     text    NOT NULL CHECK (format IN ('PDF', 'XLSX', 'CSV')),
    every      text    NOT NULL CHECK (every IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    on_day     integer CHECK (on_day BETWEEN 1 AND 28),
    receivers  uuid[]  NOT NULL CHECK (cardinality(receivers) > 0),
    paused     boolean NOT NULL DEFAULT false,
    last_on    date,
    problem    text,
    CHECK ((report IS NULL) <> (saved_id IS NULL)),
    CHECK ((every = 'DAILY') = (on_day IS NULL)),
    FOREIGN KEY (company_id, saved_id) REFERENCES reports.saved_report (company_id, id)
);

CREATE INDEX ON reports.saved_report (company_id);
CREATE INDEX ON reports.dashboard (company_id);
CREATE INDEX ON reports.schedule (company_id);
CALL platform.protect_company_table('reports.saved_report');
CALL platform.protect_company_table('reports.dashboard');
CALL platform.protect_company_table('reports.target');
CALL platform.protect_company_table('reports.schedule');
