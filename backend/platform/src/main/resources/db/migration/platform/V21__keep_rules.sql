-- How long the company keeps data that nobody needs after a while. What can be chosen comes from the modules.
CREATE TABLE platform.keep_rule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    what       text    NOT NULL,
    months     integer NOT NULL CHECK (months BETWEEN 1 AND 240),
    active     boolean NOT NULL DEFAULT false,
    -- How many are older than that, when the rule was saved.
    found      integer,
    removed    integer NOT NULL DEFAULT 0,
    ran_on     date,
    note       text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('platform.keep_rule');
CALL platform.protect_company_table('platform.keep_rule');
CREATE UNIQUE INDEX ON platform.keep_rule (company_id, what) WHERE archived_at IS NULL;
