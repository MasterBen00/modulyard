-- What the company says about its figures at the end of a month. The row without a figure is the summary of the whole month.
CREATE TABLE reports.review (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    month      date        NOT NULL CHECK (extract(day FROM month) = 1),
    figure     text,
    position   integer     NOT NULL,
    note       text,
    written_by uuid        NOT NULL REFERENCES platform.app_user,
    written_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE NULLS NOT DISTINCT (company_id, month, figure)
);
CALL platform.protect_company_table('reports.review');
