-- Questions that customers ask and answer in the open. Nothing shows before a colleague has read it.
ALTER TABLE helpdesk.settings ADD COLUMN community_open boolean NOT NULL DEFAULT false;
CREATE TABLE helpdesk.question (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    title        text        NOT NULL CHECK (btrim(title) <> ''),
    body         text,
    topic        text,
    author_name  text        NOT NULL,
    author_email text,
    state        text        NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'PUBLIC', 'HIDDEN')),
    closed       boolean     NOT NULL DEFAULT false,
    same         integer     NOT NULL DEFAULT 0,
    asked_at     timestamptz NOT NULL DEFAULT now(),
    -- In the address that stops the emails about this question.
    stop_key     uuid        NOT NULL DEFAULT gen_random_uuid(),
    words        tsvector GENERATED ALWAYS AS (setweight(to_tsvector('english', title), 'A') || setweight(to_tsvector('english', coalesce(body, '')), 'C')) STORED,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('helpdesk.question');
CALL platform.protect_company_table('helpdesk.question');
CREATE INDEX ON helpdesk.question USING gin (words);
CREATE INDEX ON helpdesk.question (company_id, asked_at);
CREATE TABLE helpdesk.question_answer (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    parent_id    uuid        NOT NULL,
    position     integer     NOT NULL,
    body         text        NOT NULL CHECK (btrim(body) <> ''),
    author_name  text,
    author_email text,
    state        text        NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'PUBLIC', 'HIDDEN')),
    from_us      boolean     NOT NULL DEFAULT false,
    best         boolean     NOT NULL DEFAULT false,
    answered_at  timestamptz NOT NULL DEFAULT now(),
    told         boolean     NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.question (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('helpdesk.question_answer');
CREATE INDEX ON helpdesk.question_answer (company_id, parent_id);
