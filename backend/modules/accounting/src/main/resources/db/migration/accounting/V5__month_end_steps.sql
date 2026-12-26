-- What has to be done before a month is closed, by whom, and who said that it was.
CREATE TABLE accounting.close_step (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    assignee_id uuid    NOT NULL REFERENCES platform.app_user,
    due_day     integer NOT NULL DEFAULT 5 CHECK (due_day BETWEEN 1 AND 28),
    needed      boolean NOT NULL DEFAULT true,
    about       text,
    UNIQUE (company_id, id)
);
CREATE TABLE accounting.close_done (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    step_id    uuid        NOT NULL,
    month      date        NOT NULL CHECK (extract(day FROM month) = 1),
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    done_at    timestamptz NOT NULL DEFAULT now(),
    note       text,
    UNIQUE (company_id, step_id, month),
    FOREIGN KEY (company_id, step_id) REFERENCES accounting.close_step (company_id, id)
);
CALL platform.make_record_table('accounting.close_step');
CALL platform.protect_company_table('accounting.close_step');
CALL platform.protect_company_table('accounting.close_done');
