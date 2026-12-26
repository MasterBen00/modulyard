-- News for everybody in the company, and who read and confirmed it.
CREATE TABLE chat.news (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    title      text    NOT NULL CHECK (btrim(title) <> ''),
    text       text    NOT NULL,
    state      text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OUT', 'ENDED')),
    confirm    boolean NOT NULL DEFAULT false,
    until      date,
    out_at     timestamptz,
    UNIQUE (company_id, id),
    CHECK (state = 'DRAFT' OR out_at IS NOT NULL)
);
CALL platform.make_record_table('chat.news');
CREATE TABLE chat.news_reading (
    company_id   uuid        NOT NULL REFERENCES platform.company,
    news_id      uuid        NOT NULL,
    person_id    uuid        NOT NULL REFERENCES platform.app_user,
    read_at      timestamptz NOT NULL DEFAULT now(),
    confirmed_at timestamptz,
    PRIMARY KEY (company_id, news_id, person_id),
    FOREIGN KEY (company_id, news_id) REFERENCES chat.news (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('chat.news');
CALL platform.protect_company_table('chat.news_reading');
