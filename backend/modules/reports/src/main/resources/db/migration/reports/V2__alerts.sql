-- A person hears about a figure once when it crosses a limit, and again only after it came back.
CREATE TABLE reports.alert (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    owner_id   uuid    NOT NULL REFERENCES platform.app_user,
    figure     text    NOT NULL,
    way        text    NOT NULL CHECK (way IN ('ABOVE', 'BELOW', 'UNUSUAL')),
    amount     numeric,
    preset     text    NOT NULL,
    crossed    boolean NOT NULL DEFAULT false,
    last_value numeric,
    checked_on date,
    problem    text,
    CHECK ((way = 'UNUSUAL') = (amount IS NULL))
);
CREATE INDEX ON reports.alert (company_id, owner_id);
CALL platform.protect_company_table('reports.alert');
