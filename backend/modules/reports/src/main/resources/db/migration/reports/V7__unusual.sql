-- Which figures were far from what they usually are, looked at once a week without anybody asking for it.
CREATE TABLE reports.unusual_week (
    company_id uuid NOT NULL REFERENCES platform.company,
    ends_on    date NOT NULL,
    PRIMARY KEY (company_id, ends_on)
);
CALL platform.protect_company_table('reports.unusual_week');

CREATE TABLE reports.unusual (
    company_id uuid    NOT NULL,
    ends_on    date    NOT NULL,
    figure     text    NOT NULL,
    value      numeric NOT NULL,
    usual      numeric NOT NULL,
    away       numeric NOT NULL,
    PRIMARY KEY (company_id, ends_on, figure),
    FOREIGN KEY (company_id, ends_on) REFERENCES reports.unusual_week ON DELETE CASCADE
);
CALL platform.protect_company_table('reports.unusual');
