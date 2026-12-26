-- How long messages stay, for all chats or one kind of chat.
CREATE TABLE chat.keep_rule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    chats      text    NOT NULL CHECK (chats IN ('ALL', 'PUBLIC', 'ANNOUNCEMENT', 'PRIVATE', 'GROUP', 'DIRECT')),
    days       integer NOT NULL CHECK (days BETWEEN 30 AND 36500),
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('chat.keep_rule');
CALL platform.protect_company_table('chat.keep_rule');
-- While this runs, nothing is deleted from the chats of this person, such as during a court case.
CREATE TABLE chat.hold (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    person_id  uuid NOT NULL REFERENCES platform.app_user,
    until      date,
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('chat.hold');
CALL platform.protect_company_table('chat.hold');
-- One person asks for the chats of somebody and says why, another one agrees.
CREATE TABLE chat.evidence (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    name        text NOT NULL CHECK (btrim(name) <> ''),
    person_id   uuid NOT NULL REFERENCES platform.app_user,
    from_date   date NOT NULL,
    to_date     date NOT NULL,
    reason      text NOT NULL,
    state       text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'AGREED', 'REFUSED')),
    asked_by    uuid NOT NULL REFERENCES platform.app_user,
    decided_by  uuid REFERENCES platform.app_user,
    open_until  date,
    UNIQUE (company_id, id),
    CHECK (to_date >= from_date),
    CHECK (decided_by <> asked_by),
    CHECK ((state = 'ASKED') = (decided_by IS NULL))
);
CALL platform.make_record_table('chat.evidence');
CALL platform.protect_company_table('chat.evidence');
CREATE INDEX ON chat.message (company_id, created_at) WHERE deleted_at IS NULL;
