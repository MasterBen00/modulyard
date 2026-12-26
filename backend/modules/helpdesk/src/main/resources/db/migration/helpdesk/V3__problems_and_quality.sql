-- One cause behind many tickets.
CREATE TABLE helpdesk.problem (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    state       text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'KNOWN', 'SOLVED')),
    person_id   uuid REFERENCES platform.app_user,
    cause       text,
    until_then  text,
    news        text,
    told_on     date,
    solved_on   date,
    UNIQUE (company_id, id),
    CHECK ((state = 'SOLVED') = (solved_on IS NOT NULL))
);
CREATE TABLE helpdesk.problem_ticket (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    ticket_id  uuid    NOT NULL,
    UNIQUE (company_id, parent_id, ticket_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.problem (company_id, id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);
CREATE TABLE helpdesk.quality (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    ticket_id  uuid    NOT NULL,
    person_id  uuid    NOT NULL REFERENCES platform.app_user,
    correct    integer NOT NULL CHECK (correct BETWEEN 1 AND 5),
    clear      integer NOT NULL CHECK (clear BETWEEN 1 AND 5),
    friendly   integer NOT NULL CHECK (friendly BETWEEN 1 AND 5),
    note       text,
    checked_on date    NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);
-- An address, or a whole place such as @example.com, whose mail makes no tickets.
CREATE TABLE helpdesk.blocked_sender (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    address    text NOT NULL CHECK (address = lower(address) AND address LIKE '%@%'),
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, address)
);
CREATE INDEX ON helpdesk.problem_ticket (company_id, ticket_id);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['problem', 'quality', 'blocked_sender'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'helpdesk.' || name);
    END LOOP;
    FOREACH name IN ARRAY ARRAY['problem', 'problem_ticket', 'quality', 'blocked_sender'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'helpdesk.' || name);
    END LOOP;
END $$;
