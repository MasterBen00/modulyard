-- A page for somebody from outside who checks us. They look and take proof with them, and change nothing.
CREATE TABLE risk.room (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    auditor    text NOT NULL,
    email      text NOT NULL,
    ends_on    date NOT NULL,
    state      text NOT NULL DEFAULT 'CLOSED' CHECK (state IN ('CLOSED', 'OPEN')),
    -- Only the hash, so nobody who reads the tables can go in.
    token_hash text,
    note       text,
    UNIQUE (company_id, id),
    -- With the company, so a copy of a company can hold the same row.
    UNIQUE (company_id, token_hash),
    CHECK ((state = 'OPEN') = (token_hash IS NOT NULL))
);
CALL platform.make_record_table('risk.room');
CALL platform.protect_company_table('risk.room');
CREATE TABLE risk.room_requirement (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid    NOT NULL REFERENCES platform.company,
    parent_id      uuid    NOT NULL,
    position       integer NOT NULL,
    requirement_id uuid    NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES risk.room (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, requirement_id) REFERENCES risk.requirement (company_id, id)
);
CALL platform.protect_company_table('risk.room_requirement');
CREATE TABLE risk.room_visit (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    room_id    uuid        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    file       text, -- empty when they looked at the page
    FOREIGN KEY (company_id, room_id) REFERENCES risk.room (company_id, id)
);
CALL platform.protect_company_table('risk.room_visit');
CREATE INDEX ON risk.room_visit (company_id, room_id, at);
