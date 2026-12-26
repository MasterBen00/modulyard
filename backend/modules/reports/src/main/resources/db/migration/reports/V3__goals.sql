-- What a figure should become by a day, and who looks after it.
CREATE TABLE reports.goal (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    figure      text    NOT NULL,
    way         text    NOT NULL CHECK (way IN ('AT_LEAST', 'AT_MOST')),
    amount      numeric NOT NULL,
    from_day    date    NOT NULL,
    to_day      date    NOT NULL CHECK (to_day > from_day),
    -- Where it stood when the goal was made. Null when it counts up from nothing, or was not known.
    start_value numeric,
    owner_id    uuid    NOT NULL REFERENCES platform.app_user,
    note        text,
    noted_at    timestamptz,
    -- What the owner heard last.
    state       text,
    last_value  numeric,
    checked_on  date,
    problem     text
);
CREATE INDEX ON reports.goal (company_id, to_day);
CALL platform.protect_company_table('reports.goal');
