-- A page where anybody reports something that is wrong, with or without a name.
CREATE TABLE risk.concern_page (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    active     boolean NOT NULL,
    intro      text CHECK (length(intro) <= 2000)
);
CREATE TABLE risk.concern (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid  NOT NULL REFERENCES platform.company,
    number      text  NOT NULL,
    subject     text  NOT NULL CHECK (subject IN ('SAFETY', 'FRAUD', 'TREATMENT', 'LAW', 'DATA', 'OTHER')),
    text        text  NOT NULL CHECK (btrim(text) <> ''),
    -- Only what the person chose to give. Nothing else about them is kept.
    sender      text,
    reach       text,
    -- Written right after the row. The code itself is shown once and kept nowhere.
    code_hash   text  UNIQUE,
    state       text  NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'WORKING', 'CLOSED')),
    handler_id  uuid REFERENCES platform.app_user,
    outcome     text,
    unread      boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (state <> 'CLOSED' OR outcome IS NOT NULL)
);
CREATE TABLE risk.concern_message (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    concern_id uuid        NOT NULL,
    -- Empty when the person who reported wrote it.
    user_id    uuid REFERENCES platform.app_user,
    text       text        NOT NULL CHECK (btrim(text) <> ''),
    at         timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, concern_id) REFERENCES risk.concern (company_id, id)
);
CREATE INDEX ON risk.concern_message (company_id, concern_id);
CALL platform.make_record_table('risk.concern');
CALL platform.protect_company_table('risk.concern_page');
CALL platform.protect_company_table('risk.concern');
CALL platform.protect_company_table('risk.concern_message');
